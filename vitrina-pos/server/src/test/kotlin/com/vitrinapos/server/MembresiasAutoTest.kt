package com.vitrinapos.server

import com.vitrinapos.data.CartLine
import com.vitrinapos.data.Memberships
import com.vitrinapos.data.Op
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.Payments
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.Repository
import com.vitrinapos.data.Time
import com.vitrinapos.data.WashPlan
import com.vitrinapos.data.WashPlanSale
import com.vitrinapos.net.AutoPayIdReq
import com.vitrinapos.net.AutoPayLinkMade
import com.vitrinapos.net.AutoPayLinkReq
import com.vitrinapos.net.DeviceCredentials
import com.vitrinapos.net.PayAccountReq
import com.vitrinapos.net.SignupRequest
import com.vitrinapos.net.TokenRequest
import com.vitrinapos.net.TokenResponse
import com.vitrinapos.net.UserLoginRequest
import com.vitrinapos.net.UserTokenResponse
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
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.nio.file.Files
import java.sql.DriverManager
import java.util.Base64
import java.util.concurrent.CountDownLatch
import kotlin.concurrent.thread
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Membresías que se cobran solas (Cobros 2 · Parte B): el cliente guarda su tarjeta por el enlace (pagando o sin cobrar),
 * la clave queda cifrada y no viaja a los equipos, el cobro del día que vence renueva una sola vez (tarea dos veces, en paralelo,
 * sin respuesta del banco), reintentos con su correo al cliente, tarjeta vencida, interruptor apagado, quitar la tarjeta, la renovación
 * deja los mismos registros que una renovación cobrada en la caja, y la práctica no registra venta, ni e-CF, ni dinero. Azul y PayPal se simulan.
 */
class MembresiasAutoTest {
    private val baseUrl = System.getenv("TEST_DATABASE_URL")!!
    private lateinit var dbName: String
    private lateinit var server: VitrinaServer
    private lateinit var mailer: LogMailer
    private val adminToken = "admin-" + Secure.token(16)
    private val day = 86_400_000L

    @BeforeTest
    fun setUp() {
        dbName = "vt_" + Secure.digits(10)
        DriverManager.getConnection(baseUrl).use { it.createStatement().execute("CREATE DATABASE $dbName") }
        val url = baseUrl.replace(Regex("/[A-Za-z0-9_]+\\?"), "/$dbName?")
        val cfg = Config(url, Files.createTempDirectory("negocios").toFile(), Secure.bytes(32), Secure.bytes(32), adminToken)
        mailer = LogMailer()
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
        return createClient { install(ContentNegotiation) { json(json) }; followRedirects = false }
    }

    private suspend inline fun <reified T> HttpClient.postJson(path: String, body: T, token: String? = null, user: String? = null): HttpResponse =
        post(path) {
            contentType(ContentType.Application.Json); setBody(body)
            header("X-Forwarded-For", "10.0.0.7")
            token?.let { header("Authorization", "Bearer $it") }
            user?.let { header("X-Usuario", it) }
        }

    private class Session(val biz: Long, val token: String, val user: String)

    private suspend fun HttpClient.business(type: String = "CARWASH", email: String = "socios@bladi.com", name: String = "Lavadero El Brillo"): Session {
        val c: DeviceCredentials = postJson("/v1/cuentas", SignupRequest(email, "Mostrador2026", "Bladimir", name, type, "1234", "Caja 1", "Android")).body()
        val t: TokenResponse = postJson("/v1/sesion/ficha", TokenRequest(c.deviceId, c.deviceSecret)).body()
        val admin = server.tenants.repo(c.businessId).db.appUserQueries.selectAll().executeAsList().single()
        val u: UserTokenResponse = postJson("/v1/sesion/usuario", UserLoginRequest(admin.id, "1234"), t.token).body()
        return Session(c.businessId, t.token, u.token)
    }

    private fun path(url: String) = "/" + url.substringAfter("://").substringAfter('/')
    private fun hidden(html: String, name: String) = Regex("name=\"$name\" value=\"([^\"]*)\"").find(html)?.groupValues?.get(1)
    private fun formAction(html: String) = Regex("action=\"([^\"]+/practica)\"").find(html)!!.groupValues[1].let { path(it) }

    private class Member(val id: Long, val plan: Long, val client: Long, val total: Long)

    /** Lavadero con su plan "Lavado ilimitado" (RD$2,500 al mes) y María Peña como socia (vendido en la caja, como siempre). */
    private fun washMember(repo: Repository, email: String = "maria@correo.do"): Member = runBlocking {
        repo.applyLocal(Op.SaveSettings(mapOf("requireCash" to "false", "businessName" to "Lavadero El Brillo")))
        repo.seedWashServices()
        val completo = repo.washServices(repo.db.productQueries.selectActive().executeAsList()).first { it.name == "Lavado completo" }
        val plan = repo.saveProduct(ProductDraft(null, "Lavado ilimitado", "", null, null, 0, 250_000, 0.0, 0.0, "servicio", true, false, null, "", isService = true,
            washPlan = WashPlan(monthly = true, washes = 0, services = listOf(completo.id), plates = 1, perDay = 1)))
        val client = repo.saveClient(null, "María Peña", "8095550133", email, "", "", "")
        val p = repo.db.productQueries.selectById(plan).executeAsOne()
        repo.recordSale(listOf(CartLine.of(p).copy(trackStock = false, service = true)), repo.db.clientQueries.selectById(client).executeAsOne(), 0,
            PaymentMethods.CASH, 1_000_000, null, washPlan = WashPlanSale(plan, listOf("A123456")))
        val m = repo.db.washMemberQueries.all().executeAsList().single()
        Member(m.id, plan, client, repo.totalsFor(listOf(CartLine.of(p)), 0).total)
    }

    private fun autoPay(repo: Repository, member: Long, kind: String = Payments.AUTO_WASH) = repo.db.autoPayQueries.byMember(kind, member).executeAsOne()
    private fun paidUntil(repo: Repository, m: Long) = repo.db.washMemberQueries.byId(m).executeAsOne().paidUntil
    private fun noon(ms: Long, plusDays: Int = 0) = Time.addDays(Time.startOfDay(ms), plusDays) + 12 * 3_600_000L

    /** Enciende la práctica y el cobro de membresías, pide el enlace y lo abre. Devuelve el enlace. */
    private suspend fun HttpClient.link(s: Session, m: Member, settings: Map<String, String> = mapOf("payPractice" to "true", "payAutoMembers" to "true")): AutoPayLinkMade {
        server.tenants.repo(s.biz).applyLocal(Op.SaveSettings(settings))
        val r = postJson("/v1/cobros/membresia/enlace", AutoPayLinkReq(Payments.AUTO_WASH, m.id), s.token, s.user)
        assertEquals(HttpStatusCode.OK, r.status, r.bodyAsText())
        return r.body()
    }

    /** Guardar la tarjeta de prueba [last4] sin cobrar (práctica). */
    private suspend fun HttpClient.saveOnly(code: String, last4: String = "4111"): String {
        val go = submitForm("/v1/tarjeta-socio/$code/ir", parameters { append("accion", "guardar"); append("guardar", "1") }) { header("X-Forwarded-For", "10.0.0.9") }
        val html = go.bodyAsText()
        assertTrue("Hoy no se cobra nada" in html || "hoy no se cobra nada" in html, html)
        return submitForm(formAction(html), parameters { append("r", "ok"); append("tarjeta", last4) }).bodyAsText()
    }

    /**
     * Azul del negocio con su API (simulada: aprueba cada venta) y la tarjeta de la membresía guardada en Azul. La práctica no
     * registra ventas, así que las pruebas de la renovación de verdad cobran con esto. Devuelve las órdenes que se le cobraron.
     */
    private suspend fun HttpClient.azulCard(s: Session, repo: Repository, autoPayId: Long): MutableList<String> {
        val ks = java.security.KeyStore.getInstance("PKCS12").apply { load(null, null) }
        val p12 = java.io.ByteArrayOutputStream().also { ks.store(it, "clave".toCharArray()) }.toByteArray()
        val keys = mapOf("merchantId" to "39038540035", "merchantName" to "LAVADERO EL BRILLO", "authKey" to "secreta", "auth1" to "uno", "auth2" to "dos",
            "azulCert" to Base64.getEncoder().encodeToString(p12), "azulCertPass" to "clave")
        assertEquals(HttpStatusCode.OK, postJson("/v1/cobros/cuenta", PayAccountReq(Payments.AZUL, "TEST", keys), s.token, s.user).status)
        val sales = java.util.Collections.synchronizedList(mutableListOf<String>())
        server.pay.azulHttp = { _, url, body, _ ->
            when {
                url.endsWith("?ProcessDatavault") -> 200 to """{"IsoCode":"00"}"""
                url.endsWith("?VerifyPayment") -> 200 to """{"Found":false}"""
                else -> {
                    sales += Regex("\"OrderNumber\":\"([^\"]+)\"").find(body)!!.groupValues[1]
                    200 to """{"ResponseCode":"ISO8583","IsoCode":"00","AuthorizationCode":"AU1","AzulOrderId":"777","CardNumber":"411111******1177"}"""
                }
            }
        }
        val now = System.currentTimeMillis()
        val v = MemberAutoPay.Vault(Payments.AZUL, "AZUL-TOKEN-1177", "Guardar mi tarjeta para renovar sola cada mes.", "10.0.0.9", now)
        repo.metaPut(MemberAutoPay.tokenKey(autoPayId), Base64.getEncoder().encodeToString(repo.platform.protect(Json.encodeToString(MemberAutoPay.Vault.serializer(), v).toByteArray())))
        repo.applyLocal(Op.AutoPayCard(autoPayId, Payments.AZUL, "Visa", "1177", "203012", now))
        return sales
    }

    @Test
    fun guardarTarjetaPorEnlaceSinCobrarYQueLaClaveNoViaje() = testApplication {
        val c = api()
        val s = c.business()
        val repo = server.tenants.repo(s.biz)
        val m = washMember(repo)
        // Con el interruptor apagado no se manda el enlace.
        repo.applyLocal(Op.SaveSettings(mapOf("payPractice" to "true")))
        assertEquals(HttpStatusCode.Conflict, c.postJson("/v1/cobros/membresia/enlace", AutoPayLinkReq(Payments.AUTO_WASH, m.id), s.token, s.user).status)
        // Un equipo no puede decir que el cliente guardó su tarjeta ni anotar un cobro.
        assertEquals(HttpStatusCode.Forbidden, c.postJson("/v1/operaciones", com.vitrinapos.net.OpRequest(Secure.token(8),
            Op.AutoPayCard(1, Payments.AZUL, "Visa", "4111", "203012", 0)), s.token, s.user).status)

        val made = c.link(s, m)
        assertTrue(made.url.endsWith("/m/${made.code}"), made.url)
        // La página pública: negocio, membresía y precio, la casilla marcada con el consentimiento y el aviso del banco.
        val page = c.get(path(made.url)).bodyAsText()
        // Para la captura de la página pública (con PAGINA_SOCIO=carpeta).
        System.getenv("PAGINA_SOCIO")?.let { java.io.File(it).apply { mkdirs() }.resolve("pagina-socio.html").writeText(page) }
        listOf("Lavadero El Brillo", "Lavado ilimitado", "RD$", "Guardar mi tarjeta para renovar sola cada mes", "checked",
            "Los números de tu tarjeta los recibe el banco, no el negocio ni Vitrina POS", "Solo guardar mi tarjeta").forEach { assertTrue(it in page, "falta «$it»") }
        // Sin marcar la casilla no se guarda nada.
        val no = c.submitForm("/v1/tarjeta-socio/${made.code}/ir", parameters { append("accion", "guardar") }).bodyAsText()
        assertTrue("hay que marcar la casilla" in no, no)

        val done = c.saveOnly(made.code)
        System.getenv("PAGINA_SOCIO")?.let { java.io.File(it).resolve("pagina-socio-guardada.html").writeText(done) }
        assertTrue("Tarjeta guardada" in done && "Visa ••4111" in done, done)
        val a = autoPay(repo, m.id)
        assertEquals(1L, a.active); assertEquals("4111", a.last4); assertEquals("Visa", a.brand); assertEquals("203012", a.expires); assertEquals(Payments.PRACTICE, a.provider)
        assertNotNull(a.consentAt)
        // Nada se cobró: ni pagos ni ventas nuevas.
        assertTrue(repo.db.paymentQueries.byAutoPay(a.id, 10).executeAsList().isEmpty())
        // La clave: cifrada en la base del negocio, con el consentimiento (texto, fecha e IP).
        val raw = repo.metaGet(MemberAutoPay.tokenKey(a.id)).orEmpty()
        val v = assertNotNull(server.memberAuto.vault(repo, a.id))
        assertTrue(v.token.startsWith("PRUEBA-")); assertFalse(v.token in raw); assertFalse("PRUEBA" in String(Base64.getDecoder().decode(raw), Charsets.ISO_8859_1))
        assertTrue(v.consent.startsWith("Guardar mi tarjeta para renovar sola cada mes. Autorizo a Lavadero El Brillo"), v.consent)
        assertEquals("10.0.0.9", v.ip)
        // Lo que reciben los equipos (/v1/cambios): marca, últimos 4 y vencimiento; nunca la clave.
        val changes = c.get("/v1/cambios?desde=0") { header("Authorization", "Bearer ${s.token}"); header("X-Usuario", s.user) }.bodyAsText()
        assertTrue("\"autoPay\"" in changes && "4111" in changes, "el equipo recibe la tarjeta para mostrarla")
        assertFalse(v.token in changes, "la clave no viaja a los equipos")
        assertFalse("autoCharge" in changes)
        // El enlace ya se usó: se cierra.
        assertTrue("ya no está activo" in c.get(path(made.url)).bodyAsText())
        // Actividad.
        assertTrue(repo.db.auditQueries.between(0, Long.MAX_VALUE).executeAsList().any { it.action == "El cliente guardó su tarjeta para renovar solo" && "Visa ••4111" in it.detail })
    }

    @Test
    fun enPracticaNoHayVentaNiFacturaNiDinero() = testApplication {
        val c = api()
        val s = c.business()
        val repo = server.tenants.repo(s.biz)
        val m = washMember(repo)
        // El negocio factura (certificado y números): un cobro de verdad llevaría su e-CF. La práctica no.
        runBlocking {
            repo.saveSettings(repo.currentSettings().copy(fiscalEnabled = true, fiscalRnc = "101010632", fiscalName = "LAVADERO EL BRILLO SRL",
                fiscalAddress = "Av. Principal #24", taxRate = 18.0, pricesIncludeTax = true))
            repo.saveFiscalRange(32, 1, 100, System.currentTimeMillis() + 300L * 86_400_000L)
        }
        repo.fiscal.installCertificate(p12, certPw.toCharArray())
        val before = paidUntil(repo, m.id)
        val sales = repo.db.saleQueries.selectBetween(0, Long.MAX_VALUE).executeAsList().size
        val docs = repo.db.fiscalQueries.recentDocs(50).executeAsList().size
        fun noMoney() {
            assertEquals(sales, repo.db.saleQueries.selectBetween(0, Long.MAX_VALUE).executeAsList().size, "sin venta")
            assertEquals(docs, repo.db.fiscalQueries.recentDocs(50).executeAsList().size, "sin e-CF")
            assertEquals(before, paidUntil(repo, m.id), "la membresía no cambia")
            // Tampoco queda para descontarlo en la caja.
            assertTrue(repo.db.paymentQueries.unapplied().executeAsList().none { it.autoPayId != null })
            assertFalse(mailer.sent.any { "Tu membresía se renovó" in it.second }, "sin recibo")
        }

        // 1) Pagar y guardar en la página del enlace (práctica): se guarda la tarjeta de prueba, nada más.
        val made = c.link(s, m)
        val go = c.submitForm("/v1/tarjeta-socio/${made.code}/ir", parameters { append("accion", "pagar"); append("guardar", "1") }) { header("X-Forwarded-For", "10.0.0.9") }.bodyAsText()
        assertTrue("Simular pago aprobado" in go && "tarjeta" in go, go)
        val back = c.submitForm(formAction(go), parameters { append("r", "ok"); append("tarjeta", "4111") })
        assertEquals(HttpStatusCode.Found, back.status)
        assertTrue("pago=practica" in back.headers["Location"].orEmpty(), back.headers["Location"])
        val done = c.get(back.headers["Location"]!!).bodyAsText()
        assertTrue("Pago de práctica aprobado" in done && "no se cobró nada" in done && "Visa ••4111" in done, done)
        assertFalse("Membresía renovada" in done)
        var a = autoPay(repo, m.id)
        assertEquals(1L, a.active); assertEquals("4111", a.last4)
        assertEquals(Payments.AUTO_PRACTICE, a.state); assertTrue(a.reason.startsWith(Payments.AUTO_PRACTICE_NOTE), a.reason)
        val p = repo.db.paymentQueries.byAutoPay(a.id, 5).executeAsList().single()
        assertEquals(Payments.PRACTICE, p.provider); assertNull(p.saleId); assertEquals(Payments.AUTO_PRACTICE_NOTE, p.message)
        // La revisión de cada 15 minutos no la registra después.
        server.memberAuto.resolveAll()
        noMoney()
        assertTrue(repo.db.auditQueries.between(0, Long.MAX_VALUE).executeAsList().any { it.action == "Cobro de práctica de una membresía" && "no se registró venta ni factura" in it.detail })

        // 2) El cobro automático del día que vence (práctica): queda como práctica, una sola vez, sin venta ni e-CF.
        val due = paidUntil(repo, m.id)
        assertEquals(0, server.memberAuto.run(s.biz, noon(due)))
        assertEquals(0, server.memberAuto.run(s.biz, noon(due)))
        val charge = repo.db.autoPayQueries.charges(a.id, due).executeAsList().single()
        assertEquals("practica", charge.state)
        val auto = repo.db.paymentQueries.byId(charge.paymentId!!).executeAsOne()
        assertEquals(Payments.APPROVED, auto.status); assertNull(auto.saleId); assertEquals(Payments.AUTO_PRACTICE_NOTE, auto.message)
        a = autoPay(repo, m.id)
        assertEquals(Payments.AUTO_PRACTICE, a.state); assertEquals(due, a.dueAt)
        server.memberAuto.resolveAll()
        // Los días siguientes no se vuelve a intentar ese vencimiento.
        server.memberAuto.run(s.biz, noon(due, 2))
        assertEquals(1, repo.db.autoPayQueries.charges(a.id, due).executeAsList().size)
        noMoney()
        assertFalse(mailer.sent.any { "no pudimos cobrar" in it.second })
    }

    @Test
    fun elDiaQueVenceCobraUnaSolaVez() = testApplication {
        val c = api()
        val s = c.business()
        val repo = server.tenants.repo(s.biz)
        val m = washMember(repo)
        c.link(s, m)
        val a = autoPay(repo, m.id)
        val charged = c.azulCard(s, repo, a.id)
        val due = paidUntil(repo, m.id)
        // Antes del día no se cobra.
        assertEquals(0, server.memberAuto.run(s.biz, noon(due, -1)))
        // El día que vence: dos tareas a la vez y otra después, una sola renovación.
        val start = CountDownLatch(1)
        val results = java.util.Collections.synchronizedList(mutableListOf<Int>())
        val ts = (1..3).map { thread { start.await(); results += server.memberAuto.run(s.biz, noon(due)) } }
        start.countDown(); ts.forEach { it.join() }
        assertEquals(0, server.memberAuto.run(s.biz, noon(due)))
        assertEquals(1, results.sum())
        assertEquals(1, charged.size)
        val pays = repo.db.paymentQueries.byAutoPay(a.id, 10).executeAsList()
        assertEquals(1, pays.size); assertEquals(Payments.APPROVED, pays.single().status); assertNotNull(pays.single().saleId)
        assertEquals(com.vitrinapos.data.Payables.nextMonth(due), paidUntil(repo, m.id))
        assertEquals("", autoPay(repo, m.id).state)
        assertTrue(mailer.sent.any { it.first == "maria@correo.do" && "Tu membresía se renovó" in it.second })
        // Al día siguiente tampoco (ya se renovó: el próximo cobro es el mes que viene).
        assertEquals(0, server.memberAuto.run(s.biz, noon(due, 1)))
        assertEquals(1, repo.db.paymentQueries.byAutoPay(a.id, 10).executeAsList().size)
    }

    @Test
    fun falloReintentosPorRenovarYSeApaga() = testApplication {
        val c = api()
        val s = c.business()
        val repo = server.tenants.repo(s.biz)
        val m = washMember(repo)
        c.saveOnly(c.link(s, m).code, "9995")
        val due = paidUntil(repo, m.id)
        assertEquals(0, server.memberAuto.run(s.biz, noon(due)))
        var a = autoPay(repo, m.id)
        assertEquals(Payments.AUTO_FAILED, a.state); assertTrue("Fondos insuficientes" in a.reason, a.reason); assertEquals(1L, a.attempts)
        assertEquals(Time.addDays(Time.startOfDay(due), 2), a.nextTryAt)
        assertTrue(repo.db.auditQueries.between(0, Long.MAX_VALUE).executeAsList().any { it.action == "No se pudo cobrar sola una membresía" })
        // Al cliente le llega un correo: el motivo, cuándo se vuelve a intentar y el enlace para pagar o cambiar la tarjeta.
        fun failMails() = mailer.sent.filter { it.first == "maria@correo.do" && it.second == "Lavadero El Brillo: no pudimos cobrar tu membresía" }
        assertEquals(1, failMails().size)
        val first = failMails().single().third
        assertTrue("Hola María" in first && "Lavado ilimitado" in first && "Visa ••9995" in first && "fondos insuficientes" in first, first)
        assertTrue("Lo intentamos otra vez el ${Time.longDate(a.nextTryAt!!)}" in first, first)
        val url = assertNotNull(Regex("https?://\\S+/m/\\S+").find(first)).value
        assertTrue(url.endsWith("/m/" + autoPay(repo, m.id).linkCode), url)
        // El enlace abre la página para pagar o cambiar la tarjeta, y es el mismo que lleva el aviso por WhatsApp.
        assertTrue("Lavado ilimitado" in c.get(path(url)).bodyAsText())
        val wa = c.postJson("/v1/cobros/membresia/enlace", AutoPayLinkReq(Payments.AUTO_WASH, m.id), s.token, s.user).body<AutoPayLinkMade>()
        assertEquals(url, wa.url)
        // La tarea otra vez el mismo día: no se repite el correo de ese intento.
        server.memberAuto.run(s.biz, noon(due))
        assertEquals(1, failMails().size)
        // Al día siguiente no se reintenta; a los 2 días sí; a los 4, el último.
        server.memberAuto.run(s.biz, noon(due, 1))
        assertEquals(1L, autoPay(repo, m.id).attempts)
        server.memberAuto.run(s.biz, noon(due, 2))
        assertEquals(2L, autoPay(repo, m.id).attempts)
        assertEquals(2, failMails().size)
        server.memberAuto.run(s.biz, noon(due, 2))
        server.memberAuto.run(s.biz, noon(due, 3))
        assertEquals(2, failMails().size)
        server.memberAuto.run(s.biz, noon(due, 4))
        a = autoPay(repo, m.id)
        assertEquals(3L, a.attempts); assertEquals(0L, a.active); assertEquals(Payments.AUTO_OFF, a.state)
        assertTrue("No se pudo cobrar 3 veces" in a.reason, a.reason)
        assertEquals(3, failMails().size)
        val last = failMails().last().third
        assertTrue("último intento" in last && "/m/" in last, last)
        server.memberAuto.run(s.biz, noon(due, 5))
        assertEquals(3, failMails().size)
        assertEquals(3, repo.db.paymentQueries.byAutoPay(a.id, 10).executeAsList().size)
        assertTrue(repo.db.paymentQueries.byAutoPay(a.id, 10).executeAsList().all { it.status == Payments.DECLINED && it.saleId == null })
        assertEquals(due, paidUntil(repo, m.id))
    }

    @Test
    fun tarjetaVencidaEInterruptorApagado() = testApplication {
        val c = api()
        val s = c.business()
        val repo = server.tenants.repo(s.biz)
        val m = washMember(repo)
        c.saveOnly(c.link(s, m).code)
        val a = autoPay(repo, m.id)
        val due = paidUntil(repo, m.id)
        // Interruptor del negocio apagado: no se cobra.
        repo.applyLocal(Op.SaveSettings(mapOf("payAutoMembers" to "false")))
        assertEquals(0, server.memberAuto.run(s.biz, noon(due)))
        assertTrue(repo.db.paymentQueries.byAutoPay(a.id, 10).executeAsList().isEmpty())
        repo.applyLocal(Op.SaveSettings(mapOf("payAutoMembers" to "true")))
        // La tarjeta vence este mes (antes del cobro): no se intenta y queda en "Por renovar" con "Tarjeta vencida".
        val ym = Time.local(System.currentTimeMillis()).date.let { "${it.year}${it.monthNumber.toString().padStart(2, '0')}" }
        repo.applyLocal(Op.AutoPayCard(a.id, Payments.PRACTICE, "Visa", "4111", ym, System.currentTimeMillis()))
        assertEquals(1L, autoPay(repo, m.id).active)
        assertEquals(0, server.memberAuto.run(s.biz, noon(due)))
        val b = autoPay(repo, m.id)
        assertEquals(Payments.AUTO_EXPIRED_CARD, b.state); assertEquals("Tarjeta vencida", b.reason); assertEquals(0L, b.active)
        assertTrue(repo.db.paymentQueries.byAutoPay(a.id, 10).executeAsList().isEmpty())
        // Correo al cliente con el enlace para poner otra tarjeta; una sola vez por ese vencimiento.
        fun expiredMails() = mailer.sent.filter { it.first == "maria@correo.do" && it.second == "Lavadero El Brillo: no pudimos cobrar tu membresía" }
        assertEquals(1, expiredMails().size)
        assertTrue("está vencida" in expiredMails().single().third && "/m/" in expiredMails().single().third, expiredMails().single().third)
        repo.applyLocal(Op.AutoPayCard(a.id, Payments.PRACTICE, "Visa", "4111", ym, System.currentTimeMillis()))
        assertEquals(0, server.memberAuto.run(s.biz, noon(due)))
        assertEquals(1, expiredMails().size)
        // Encenderlo otra vez desde la app con la tarjeta vencida no se puede.
        val r = c.postJson("/v1/operaciones", com.vitrinapos.net.OpRequest(Secure.token(8), Op.SetAutoPay(a.id, true)), s.token, s.user)
        assertEquals(HttpStatusCode.UnprocessableEntity, r.status, r.bodyAsText())
        assertTrue("vence antes del próximo cobro" in r.bodyAsText(), r.bodyAsText())
        // Con otra tarjeta vigente, el interruptor de la app lo enciende y lo apaga.
        repo.applyLocal(Op.AutoPayCard(a.id, Payments.PRACTICE, "Visa", "4111", "203012", System.currentTimeMillis()))
        assertEquals(HttpStatusCode.OK, c.postJson("/v1/operaciones", com.vitrinapos.net.OpRequest(Secure.token(8), Op.SetAutoPay(a.id, false)), s.token, s.user).status)
        assertEquals(0L, autoPay(repo, m.id).active)
        assertEquals(0, server.memberAuto.run(s.biz, noon(due)))
        assertEquals(HttpStatusCode.OK, c.postJson("/v1/operaciones", com.vitrinapos.net.OpRequest(Secure.token(8), Op.SetAutoPay(a.id, true)), s.token, s.user).status)
        assertEquals(1L, autoPay(repo, m.id).active)
    }

    @Test
    fun sinCorreoDelClienteQuedaSoloElAvisoDeWhatsApp() = testApplication {
        val c = api()
        val s = c.business()
        val repo = server.tenants.repo(s.biz)
        val m = washMember(repo, email = "")
        c.saveOnly(c.link(s, m).code, "9995")
        val due = paidUntil(repo, m.id)
        assertEquals(0, server.memberAuto.run(s.biz, noon(due)))
        val a = autoPay(repo, m.id)
        assertEquals(Payments.AUTO_FAILED, a.state); assertEquals(1L, a.attempts)
        assertTrue(mailer.sent.none { "no pudimos cobrar" in it.second })
        // Sigue su calendario de reintentos como siempre.
        server.memberAuto.run(s.biz, noon(due, 2))
        assertEquals(2L, autoPay(repo, m.id).attempts)
    }

    /** Certificado de prueba para firmar (como en las pruebas de la DGII). */
    private val certPw = "clave-de-prueba"
    private val p12: ByteArray by lazy {
        val f = java.io.File(Files.createTempDirectory("c").toFile(), "c.p12")
        val keytool = java.io.File(System.getProperty("java.home"), "bin/keytool").path
        val p = ProcessBuilder(keytool, "-genkeypair", "-alias", "f", "-keyalg", "RSA", "-keysize", "2048", "-dname",
            "CN=MARIA PEREZ, SERIALNUMBER=00113918205, C=DO", "-validity", "365", "-storetype", "PKCS12",
            "-keystore", f.path, "-storepass", certPw, "-keypass", certPw).redirectErrorStream(true).start()
        p.inputStream.readBytes(); check(p.waitFor() == 0)
        f.readBytes()
    }

    @Test
    fun conFacturacionElectronicaLaRenovacionLlevaSuComprobante() = testApplication {
        val c = api()
        val s = c.business()
        val repo = server.tenants.repo(s.biz)
        val m = washMember(repo)
        c.link(s, m)
        val a = autoPay(repo, m.id)
        c.azulCard(s, repo, a.id)
        // El negocio factura en la nube (certificado en la nube) pero se le acabaron los números E32.
        runBlocking {
            repo.saveSettings(repo.currentSettings().copy(fiscalEnabled = true, fiscalRnc = "101010632", fiscalName = "LAVADERO EL BRILLO SRL",
                fiscalAddress = "Av. Principal #24", taxRate = 18.0, pricesIncludeTax = true))
        }
        repo.fiscal.installCertificate(p12, certPw.toCharArray())
        val due = paidUntil(repo, m.id)
        // Se cobra, pero la venta no se puede firmar: el cobro queda aprobado y la membresía dice qué falta (no se cobra otra vez).
        assertEquals(1, server.memberAuto.run(s.biz, noon(due)))
        val p = repo.db.paymentQueries.byAutoPay(a.id, 5).executeAsList().single()
        assertEquals(Payments.APPROVED, p.status); assertNull(p.saleId)
        val pending = autoPay(repo, m.id)
        assertEquals(Payments.AUTO_PENDING_SALE, pending.state); assertTrue("falta registrar la renovación" in pending.reason, pending.reason)
        assertEquals(due, paidUntil(repo, m.id))
        server.memberAuto.run(s.biz, noon(due))
        assertEquals(1, repo.db.paymentQueries.byAutoPay(a.id, 5).executeAsList().size)
        // Con números, la revisión de cada 15 minutos registra la renovación con su comprobante, como una venta de la caja en línea.
        runBlocking { repo.saveFiscalRange(32, 1, 100, System.currentTimeMillis() + 300L * 86_400_000L) }
        server.memberAuto.resolveAll()
        val sale = repo.db.saleQueries.selectById(assertNotNull(repo.db.paymentQueries.byId(p.id).executeAsOne().saleId)).executeAsOne()
        val doc = repo.db.fiscalQueries.recentDocs(5).executeAsList().single { it.saleId == sale.id }
        assertEquals(32L, doc.type); assertEquals(sale.total, doc.total)
        assertEquals(com.vitrinapos.data.Payables.nextMonth(due), paidUntil(repo, m.id))
        assertEquals("", autoPay(repo, m.id).state)
    }

    @Test
    fun paypalGuardaAlPagarYDespuesCobraSolo() = testApplication {
        val c = api()
        val s = c.business()
        val repo = server.tenants.repo(s.biz)
        val m = washMember(repo)
        val firstSale = repo.db.washMemberQueries.byId(m.id).executeAsOne().saleId
        val firstDue = paidUntil(repo, m.id)
        val calls = java.util.Collections.synchronizedList(mutableListOf<Pair<String, String?>>())
        var captured = ""
        server.pay.paypalHttp = { method, url, body, h ->
            calls += "$method ${url.substringAfter(".com")}" to body
            when {
                url.endsWith("/v1/oauth2/token") -> 200 to """{"access_token":"T"}"""
                url.endsWith("/v2/checkout/orders") && "vault_id" in body!! -> {
                    assertEquals("VAULT-MARIA", Regex("\"vault_id\":\"([^\"]+)\"").find(body)!!.groupValues[1])
                    val value = Regex("\"value\":\"([0-9.]+)\"").find(body)!!.groupValues[1]
                    201 to """{"id":"ORDAUTO","status":"COMPLETED","purchase_units":[{"payments":{"captures":[{"id":"CAPA","status":"COMPLETED","amount":{"currency_code":"USD","value":"$value"}}]}}]}"""
                }
                url.endsWith("/v2/checkout/orders") -> {
                    assertTrue("\"store_in_vault\":\"ON_SUCCESS\"" in body!!, body)
                    captured = Regex("\"value\":\"([0-9.]+)\"").find(body)!!.groupValues[1]
                    201 to """{"id":"ORD1","links":[{"rel":"payer-action","href":"https://www.sandbox.paypal.com/checkoutnow?token=ORD1"}]}"""
                }
                method == "DELETE" -> 204 to ""
                else -> 201 to """{"id":"ORD1","status":"COMPLETED","payment_source":{"paypal":{"email_address":"maria.pena@gmail.com","attributes":{"vault":{"id":"VAULT-MARIA","status":"VAULTED"}}}},
                    "purchase_units":[{"payments":{"captures":[{"id":"CAP9","status":"COMPLETED","amount":{"currency_code":"USD","value":"$captured"}}]}}]}"""
            }
        }
        repo.applyLocal(Op.SaveSettings(mapOf("payPaypalRate" to "6000")))
        assertEquals(HttpStatusCode.OK, c.postJson("/v1/cobros/cuenta", PayAccountReq(Payments.PAYPAL, "TEST", mapOf("clientId" to "id", "secret" to "sec")), s.token, s.user).status)
        val made = c.link(s, m, mapOf("payAutoMembers" to "true"))
        val page = c.get(path(made.url)).bodyAsText()
        assertTrue("Pagar con PayPal" in page && "o la cuenta de PayPal" in page, page)
        assertFalse("Solo guardar mi tarjeta" in page, "PayPal guarda la cuenta solo al pagar")
        val go = c.submitForm("/v1/tarjeta-socio/${made.code}/ir", parameters { append("accion", "paypal"); append("guardar", "1") })
        assertEquals(HttpStatusCode.Found, go.status)
        val order = repo.db.paymentQueries.byAutoPay(autoPay(repo, m.id).id, 5).executeAsList().single().orderNumber
        val back = c.get("/v1/pago/m.${made.code}/$order/vuelta?token=ORD1")
        assertTrue("pago=ok" in back.headers["Location"].orEmpty(), back.headers["Location"])
        val a = autoPay(repo, m.id)
        assertEquals(Payments.PAYPAL, a.provider); assertEquals("PayPal", a.brand); assertEquals(1L, a.active)
        // Igual que la renovación en la caja: la venta del plan, a nombre de la socia, pagada con el cobro en línea (no entra a la caja).
        val paid = repo.db.paymentQueries.byAutoPay(a.id, 5).executeAsList().single()
        assertEquals(Payments.APPROVED, paid.status); assertEquals(Payments.RENEWAL, paid.kind); assertEquals(m.total, paid.amount)
        val sale = repo.db.saleQueries.selectById(assertNotNull(paid.saleId)).executeAsOne()
        assertEquals(m.client, sale.clientId); assertEquals(m.total, sale.total); assertEquals(PaymentMethods.CARD, sale.paymentMethod)
        assertEquals(listOf(m.plan), repo.db.saleQueries.itemsBySale(sale.id).executeAsList().map { it.productId })
        val wm = repo.db.washMemberQueries.byId(m.id).executeAsOne()
        assertEquals(sale.id, wm.saleId); assertEquals(firstSale, wm.prevSaleId); assertEquals(com.vitrinapos.data.Payables.nextMonth(firstDue), wm.paidUntil)
        assertTrue(repo.db.auditQueries.between(0, Long.MAX_VALUE).executeAsList().any { it.action == "Membresía renovada sola" })
        assertTrue(mailer.sent.any { it.first == "maria@correo.do" && "Tu membresía se renovó" in it.second && "Lavado ilimitado" in it.third })
        assertEquals("VAULT-MARIA", server.memberAuto.vault(repo, a.id)!!.token)
        val renewed = paidUntil(repo, m.id)
        // El día que vence se cobra solo con la cuenta guardada (pedido de un paso con vault_id).
        assertEquals(1, server.memberAuto.run(s.biz, noon(renewed)))
        assertEquals(1, calls.count { it.second?.contains("vault_id") == true })
        assertEquals(com.vitrinapos.data.Payables.nextMonth(renewed), paidUntil(repo, m.id))
        // Quitar: también en PayPal.
        c.postJson("/v1/cobros/membresia/quitar", AutoPayIdReq(a.id), s.token, s.user)
        server.background.drain() // borrar en el banco va en la fila de fondo
        assertTrue(calls.any { it.first == "DELETE /v3/vault/payment-tokens/VAULT-MARIA" })
    }

    @Test
    fun azulSinRespuestaSeConsultaYQuitarBorraLaClave() = testApplication {
        val c = api()
        val s = c.business()
        val repo = server.tenants.repo(s.biz)
        val m = washMember(repo)
        // Azul del negocio con su API: Auth1, Auth2 y el certificado (.p12 con su contraseña).
        val ks = java.security.KeyStore.getInstance("PKCS12").apply { load(null, null) }
        val p12 = java.io.ByteArrayOutputStream().also { ks.store(it, "clave".toCharArray()) }.toByteArray()
        val keys = mapOf("merchantId" to "39038540035", "merchantName" to "LAVADERO EL BRILLO", "authKey" to "secreta", "auth1" to "uno", "auth2" to "dos",
            "azulCert" to Base64.getEncoder().encodeToString(p12), "azulCertPass" to "clave")
        assertEquals(HttpStatusCode.BadRequest, c.postJson("/v1/cobros/cuenta", PayAccountReq(Payments.AZUL, "TEST", keys + ("azulCertPass" to "otra")), s.token, s.user).status)
        assertEquals(HttpStatusCode.OK, c.postJson("/v1/cobros/cuenta", PayAccountReq(Payments.AZUL, "TEST", keys), s.token, s.user).status)
        assertTrue(Payments.parseAccounts(repo.currentSettings().payAccounts).single { it.provider == Payments.AZUL }.vault)
        assertEquals(listOf(Payments.AZUL), Payments.autoProviders(repo.currentSettings()))
        // El cliente guarda su tarjeta en Azul sin pagar (TrxType CREATE); la respuesta firmada trae la clave.
        val made = c.link(s, m, mapOf("payAutoMembers" to "true"))
        val go = c.submitForm("/v1/tarjeta-socio/${made.code}/ir", parameters { append("accion", "guardar"); append("guardar", "1") }).bodyAsText()
        assertEquals("CREATE", hidden(go, "TrxType")); assertEquals("1", hidden(go, "SaveToDataVault"))
        val t = linkedMapOf("IsoCode" to "00", "ResponseMessage" to "APROBADA", "ErrorDescription" to "", "CardNumber" to "411111******1177",
            "DataVaultToken" to "AZUL-TOKEN-1177", "DataVaultExpiration" to "202912", "DataVaultBrand" to "VISA")
        t["AuthHash"] = PayEngine.hmac512("secreta", (t.values.joinToString("") + "secreta").toByteArray(Charsets.UTF_16LE))
        val saved = c.get("/v1/tarjeta-socio/${made.code}/vuelta/aprobado?" + t.entries.joinToString("&") { "${it.key}=${java.net.URLEncoder.encode(it.value, "UTF-8")}" }).bodyAsText()
        assertTrue("Visa ••1177" in saved, saved)
        val a = autoPay(repo, m.id)
        assertEquals("1177", a.last4); assertEquals(Payments.AZUL, a.provider)

        // El día que vence Azul cobra pero la respuesta se pierde: no se cobra otra vez; se le pregunta (VerifyPayment).
        val sales = mutableListOf<String>(); val charged = HashMap<String, String>(); val deleted = mutableListOf<String>()
        var timeout = true; var verifyDown = true
        val j = Json { ignoreUnknownKeys = true }
        server.pay.azulHttp = { k, url, body, h ->
            assertEquals("uno", h["Auth1"]); assertEquals("39038540035", k.store); assertNotNull(k.certBytes)
            val f = j.parseToJsonElement(body).jsonObject.mapValues { it.value.jsonPrimitive.content }
            when {
                url.endsWith("?VerifyPayment") -> {
                    if (verifyDown) throw java.io.IOException("sin respuesta")
                    val amt = charged[f["CustomOrderId"]]
                    200 to (if (amt == null) """{"Found":false}""" else """{"Found":true,"IsoCode":"00","Amount":"$amt","AuthorizationCode":"AU1","AzulOrderId":"777","CardNumber":"411111******1177"}""")
                }
                url.endsWith("?ProcessDatavault") -> { deleted += f["DataVaultToken"]!!; 200 to """{"IsoCode":"00"}""" }
                else -> {
                    assertEquals("AZUL-TOKEN-1177", f["DataVaultToken"]); assertEquals("", f["CardNumber"])
                    sales += f["OrderNumber"]!!; charged[f["CustomOrderId"]!!] = f["Amount"]!!
                    if (timeout) throw java.net.http.HttpTimeoutException("se cortó")
                    200 to """{"ResponseCode":"ISO8583","IsoCode":"00","AuthorizationCode":"AU1","AzulOrderId":"777","CardNumber":"411111******1177"}"""
                }
            }
        }
        val due = paidUntil(repo, m.id)
        assertEquals(0, server.memberAuto.run(s.biz, noon(due)))
        assertEquals(1, sales.size)
        assertEquals(Payments.AUTO_UNSURE, autoPay(repo, m.id).state)
        // Otra vuelta el mismo día y a los 2 días: sin saber cómo quedó, no se cobra otra vez.
        server.memberAuto.run(s.biz, noon(due))
        server.memberAuto.run(s.biz, noon(due, 2))
        assertEquals(1, sales.size)
        assertEquals(due, paidUntil(repo, m.id))
        // Azul responde la consulta: se cobró. Se renueva una sola vez.
        verifyDown = false
        server.memberAuto.resolveAll(System.currentTimeMillis() + 3_600_000L)
        assertEquals(1, sales.size)
        assertEquals(com.vitrinapos.data.Payables.nextMonth(due), paidUntil(repo, m.id))
        val p = repo.db.paymentQueries.byAutoPay(a.id, 10).executeAsList().single()
        assertEquals(Payments.APPROVED, p.status); assertNotNull(p.saleId)
        server.memberAuto.resolveAll(System.currentTimeMillis() + 7_200_000L)
        assertEquals(1, repo.db.saleQueries.selectBetween(0, Long.MAX_VALUE).executeAsList().count { it.deviceId == Payments.CLOUD_DEVICE })

        // Quitar la tarjeta: se borra aquí y en Azul; ya no se cobra sola.
        val r = c.postJson("/v1/cobros/membresia/quitar", AutoPayIdReq(a.id), s.token, s.user)
        assertEquals(HttpStatusCode.OK, r.status, r.bodyAsText())
        server.background.drain() // borrar en el banco va en la fila de fondo
        assertEquals(listOf("AZUL-TOKEN-1177"), deleted)
        assertNull(server.memberAuto.vault(repo, a.id))
        assertEquals("", repo.metaGet(MemberAutoPay.tokenKey(a.id)))
        val cleared = autoPay(repo, m.id)
        assertEquals(0L, cleared.active); assertEquals("", cleared.last4)
        timeout = false
        assertEquals(0, server.memberAuto.run(s.biz, noon(paidUntil(repo, m.id))))
        assertEquals(1, sales.size)
    }

    @Test
    fun centroDeMasajesTambien() = testApplication {
        val c = api()
        val s = c.business("SPA", "spa@bladi.com", "Centro Relax")
        val repo = server.tenants.repo(s.biz)
        repo.applyLocal(Op.SaveSettings(mapOf("requireCash" to "false", "businessName" to "Centro Relax", "payPractice" to "true", "payAutoMembers" to "true")))
        val plan = runBlocking {
            repo.saveProduct(ProductDraft(null, "Relax mensual", "", null, null, 0, 300_000, 0.0, 0.0, "servicio", true, false, null, "", isService = true,
                sessions = 4, sessionDays = 30, membership = true))
        }
        val client = runBlocking { repo.saveClient(null, "Ana Rosario", "8095550144", "", "", "", "") }
        runBlocking {
            repo.recordSale(listOf(CartLine.of(repo.db.productQueries.selectById(plan).executeAsOne())), repo.db.clientQueries.selectById(client).executeAsOne(),
                0, PaymentMethods.CASH, 1_000_000, null)
        }
        val ms = repo.db.membershipQueries.all().executeAsList().single()
        val r = c.postJson("/v1/cobros/membresia/enlace", AutoPayLinkReq(Payments.AUTO_SPA, ms.id), s.token, s.user)
        assertEquals(HttpStatusCode.OK, r.status, r.bodyAsText())
        c.azulCard(s, repo, r.body<AutoPayLinkMade>().id)
        val due = ms.paidUntil
        assertEquals(1, server.memberAuto.run(s.biz, noon(due)))
        val after = repo.db.membershipQueries.byId(ms.id).executeAsOne()
        assertEquals(com.vitrinapos.data.Payables.nextMonth(due), after.paidUntil); assertEquals(Memberships.ACTIVE, after.status)
        // Su paquete del mes con sus 4 sesiones, como al cobrarlo en la caja.
        assertEquals(2, repo.db.spaQueries.membershipPackages(client, plan).executeAsList().size)
    }
}
