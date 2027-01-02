package com.vitrinapos.server

import com.vitrinapos.data.Op
import com.vitrinapos.data.Payments
import com.vitrinapos.data.Roles
import com.vitrinapos.net.ApiResponse
import com.vitrinapos.net.Crypto
import com.vitrinapos.net.DeviceCredentials
import com.vitrinapos.net.Entitlements
import com.vitrinapos.net.OpRequest
import com.vitrinapos.net.PlanChangeRequest
import com.vitrinapos.net.PlanChangeResult
import com.vitrinapos.net.PlanChangeView
import com.vitrinapos.net.PlanPayRequest
import com.vitrinapos.net.PlanPayStart
import com.vitrinapos.net.PlanQuote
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
import kotlinx.serialization.json.Json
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
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Cambiar de plan (maqueta aprobada, frame D): subir con el descuento de lo que le quedaba (y días de más si sobra), bajar
 * programado para cuando termine lo pagado (y cancelarlo), la prueba gratis, el plan vencido, la transferencia aprobada en el
 * panel, la renovación automática con el precio nuevo, los módulos del plan nuevo y quién puede.
 */
class CambioPlanTest {
    private val baseUrl = System.getenv("TEST_DATABASE_URL")!!
    private lateinit var dbName: String
    private lateinit var server: VitrinaServer
    private lateinit var mailer: LogMailer
    private val adminToken = "admin-" + Secure.token(16)
    private val day = 86_400_000L
    private val photo = java.util.Base64.getEncoder().encodeToString(ByteArray(5_000) { it.toByte() }.also { it[0] = 0xFF.toByte(); it[1] = 0xD8.toByte(); it[2] = 0xFF.toByte() })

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
            header("X-Forwarded-For", "10.0.0.12")
            token?.let { header("Authorization", "Bearer $it") }
            user?.let { header("X-Usuario", it) }
        }

    private class Session(val biz: Long, val token: String, val user: String)

    /** Un centro de masajes con el plan [plan] (en la prueba gratis). */
    private suspend fun HttpClient.business(email: String = "spa@armonia.com", plan: String = "masajes-basico", type: String = "SPA"): Session {
        val c: DeviceCredentials = postJson("/v1/cuentas", SignupRequest(email, "Mostrador2026", "Daniela", "Spa Armonía", type, "1234", "Caja 1", "Android", plan = plan)).body()
        val t: TokenResponse = postJson("/v1/sesion/ficha", TokenRequest(c.deviceId, c.deviceSecret)).body()
        val admin = server.tenants.repo(c.businessId).db.appUserQueries.selectAll().executeAsList().single()
        val u: UserTokenResponse = postJson("/v1/sesion/usuario", UserLoginRequest(admin.id, "1234"), t.token).body()
        return Session(c.businessId, t.token, u.token)
    }

    private suspend fun HttpClient.plans(s: Session): PlanChangeView = get("/v1/cobro/planes") { header("Authorization", "Bearer ${s.token}"); header("X-Usuario", s.user) }.body()
    private suspend fun HttpClient.quote(s: Session, plan: String, months: Int = 1): PlanQuote =
        postJson("/v1/cobro/cotizar", PlanChangeRequest(plan, months), s.token, s.user).also { assertEquals(HttpStatusCode.OK, it.status, it.bodyAsText()) }.body()
    private suspend fun HttpClient.change(s: Session, plan: String, months: Int = 1, method: String = "", image: String = ""): HttpResponse =
        postJson("/v1/cobro/cambiar", PlanChangeRequest(plan, months, method, "88123", image), s.token, s.user)
    private fun path(url: String) = "/" + url.substringAfter("://").substringAfter('/')
    private fun localNoon(ms: Long, plusDays: Int) =
        java.time.Instant.ofEpochMilli(ms).atZone(Tenants.ZONE).toLocalDate().plusDays(plusDays.toLong()).atTime(12, 0).atZone(Tenants.ZONE).toInstant().toEpochMilli()
    private fun ent(biz: Long): Entitlements { server.control.forgetCache(); return server.entitlements(biz) }
    private fun near(expected: Long, actual: Long?) = assertTrue(actual != null && kotlin.math.abs(expected - actual) < 120_000, "se esperaba $expected y es $actual")

    /** Pagado hasta [until], sin prueba gratis encima. */
    private fun paid(biz: Long, until: Long) {
        DriverManager.getConnection(baseUrl.replace(Regex("/[A-Za-z0-9_]+\\?"), "/$dbName?")).use {
            it.createStatement().execute("UPDATE suscripcion SET prueba_hasta = NULL WHERE negocio_id = $biz")
        }
        server.control.setPaidUntil(biz, until)
        server.control.forgetCache()
    }

    /** PayPal simulado que cobra exactamente lo pedido. */
    private fun fakePaypal(usd: () -> Long) {
        server.billing.env = mapOf("PAYPAL_CLIENT_ID" to "id", "PAYPAL_SECRET" to "secreto")::get
        server.pay.paypalHttp = { _, url, _, _ ->
            when {
                url.endsWith("/v1/oauth2/token") -> 200 to """{"access_token":"T"}"""
                url.endsWith("/v2/checkout/orders") -> 201 to """{"id":"ORD1","links":[{"rel":"payer-action","href":"https://www.sandbox.paypal.com/checkoutnow?token=ORD1"}]}"""
                else -> 201 to """{"id":"ORD1","status":"COMPLETED","purchase_units":[{"payments":{"captures":[{"id":"CAP1","status":"COMPLETED","amount":{"currency_code":"USD","value":"${server.pay.usdValue(usd())}"}}]}}]}"""
            }
        }
    }

    /** Paga con PayPal la página [url] del pago [id] y devuelve lo que dice la vuelta. */
    private suspend fun HttpClient.payPaypal(url: String): String {
        val p = path(url)
        get(p)
        submitForm("$p/ir", parameters { })
        return get("$p/vuelta?token=ORD1&PayerID=X").bodyAsText()
    }

    private suspend fun HttpClient.paypalOn(): Long {
        postJson("/admin/v1/cobros/ajustes", BillingSettings(accounts = "Banco Popular · 123", card = false, paypalOn = true, rate = 5935), adminToken)
        return 0
    }

    @Test
    fun subirConLoQueLeQuedabaYPaypalCambiaAlMomento() = testApplication {
        val c = api()
        val s = c.business()
        val now = System.currentTimeMillis()
        paid(s.biz, localNoon(now, 18))
        c.paypalOn()
        var usd = 0L
        fakePaypal { usd }

        // La pantalla: los 3 planes de masajes, el suyo marcado y el recomendado; 3 períodos de cada uno.
        val v = c.plans(s)
        assertEquals(listOf("masajes-basico", "spa", "masajes-pro"), v.plans.map { it.id })
        assertTrue(v.plans.first { it.id == "masajes-basico" }.current)
        assertTrue(v.plans.first { it.id == "spa" }.recommended)
        assertEquals(9, v.quotes.size)
        assertEquals(listOf("paypal", "transferencia"), v.methods)

        // Subir: 100,000 / 30 × 18 días = 60,000 de descuento; paga 199,000 − 60,000.
        val q = c.quote(s, "spa")
        assertEquals(PlanChanges.UP, q.kind)
        assertEquals(199_000, q.price); assertEquals(60_000, q.credit); assertEquals(18, q.creditDays); assertEquals(139_000, q.toPay)
        assertEquals("Masajes Esencial", q.fromPlanName)
        near(PlanChanges.plus(now, 1), q.until)
        assertEquals(1_990_000, c.quote(s, "spa", 12).price)

        val r: PlanChangeResult = c.change(s, "spa", 1, "paypal").also { assertEquals(HttpStatusCode.OK, it.status, it.bodyAsText()) }.body()
        assertFalse(r.done)
        val p = server.control.payment(r.paymentId)!!
        assertEquals(139_000, p.amount); assertEquals("spa", p.changeTo); assertEquals("spa", p.plan)
        // Mientras no se paga, sigue igual.
        assertEquals("masajes-basico", ent(s.biz).plan)
        usd = p.usd
        val back = c.payPaypal(r.url)
        assertTrue("¡Pago recibido!" in back, back)
        val e = ent(s.biz)
        assertEquals("spa", e.plan); assertEquals("ACTIVE", e.state)
        near(PlanChanges.plus(now, 1), server.control.subscription(s.biz)!!.paidUntil)
        val until = server.control.subscription(s.biz)!!.paidUntil
        // El aviso de PayPal que llega otra vez no cambia nada.
        c.get(path(r.url) + "/vuelta?token=ORD1&PayerID=X")
        assertEquals(until, server.control.subscription(s.biz)!!.paidUntil)
        assertEquals(1, server.control.paymentsOf(s.biz).count { it.state == "aprobado" })
        assertTrue(server.control.adminActivity().any { it.first == "Cambió de plan (el cliente)" })
    }

    @Test
    fun loQueLeQuedabaValeMasQueElPrecioSonDiasDeMas() = testApplication {
        val c = api()
        val s = c.business()
        val now = System.currentTimeMillis()
        paid(s.biz, localNoon(now, 300))
        // 100,000 / 30 × 300 = 1,000,000; el mes cuesta 199,000: sobran 801,000 = 120 días del plan nuevo (199,000 al mes).
        val q = c.quote(s, "spa")
        assertEquals(1_000_000, q.credit); assertEquals(0, q.toPay); assertEquals(120, q.extraDays)
        near(PlanChanges.plus(now, 1, 120), q.until)
        val r: PlanChangeResult = c.change(s, "spa").also { assertEquals(HttpStatusCode.OK, it.status, it.bodyAsText()) }.body()
        assertTrue(r.done, r.message)
        assertEquals("spa", r.entitlements!!.plan)
        near(PlanChanges.plus(now, 1, 120), server.control.subscription(s.biz)!!.paidUntil)
        assertTrue(server.control.paymentsOf(s.biz).isEmpty())
        // La renovación automática, después del cambio, cobra el precio del plan nuevo.
        server.autoRenew.store(s.biz, Payments.AZUL, VaultCard("734016F2-00E5-4611-948C-8179FB2B8C74", "Visa", "4021", "202812"), 1, "10.0.0.12", AutoRenew.consentText(1))
        assertEquals(199_000, server.autoRenew.info(s.biz)!!.nextAmount)
    }

    @Test
    fun bajarQuedaProgramadoYEntraElDiaQueTermina() = testApplication {
        val c = api()
        val s = c.business(plan = "spa")
        val now = System.currentTimeMillis()
        val until = localNoon(now, 10)
        paid(s.biz, until)
        // 3 equipos y el Básico permite 1: se avisa antes (no se quitan solos).
        server.control.addDevice("eq_b", s.biz, "Caja 2", "Android", "x")
        server.control.addDevice("eq_c", s.biz, "Caja 3", "Android", "x")
        val q = c.quote(s, "masajes-basico")
        assertEquals(PlanChanges.DOWN, q.kind)
        assertEquals(0, q.toPay); assertEquals(until, q.from); assertNull(q.until)
        assertTrue(q.warnings.any { "tienes 3" in it && "quitar 2" in it }, q.warnings.toString())
        val r: PlanChangeResult = c.change(s, "masajes-basico").also { assertEquals(HttpStatusCode.OK, it.status, it.bodyAsText()) }.body()
        assertTrue(r.done); assertTrue("sin pagar nada hoy" in r.message, r.message)
        var e = ent(s.biz)
        assertEquals("spa", e.plan)
        assertEquals("masajes-basico", e.scheduledPlan); assertEquals("Masajes Esencial", e.scheduledPlanName); assertEquals(until, e.scheduledFrom)
        assertTrue(server.control.paymentsOf(s.biz).isEmpty())

        // Antes del día no cambia; el día que termina lo pagado (hora de RD), una sola vez.
        assertEquals(0, server.planChanges.applyDue(now))
        assertEquals(0, server.planChanges.applyDue(localNoon(now, 9)))
        assertEquals(1, server.planChanges.applyDue(java.time.Instant.ofEpochMilli(until).atZone(Tenants.ZONE).toLocalDate().atStartOfDay(Tenants.ZONE).toInstant().toEpochMilli() + 60_000))
        assertEquals(0, server.planChanges.applyDue(localNoon(now, 11)))
        e = ent(s.biz)
        assertEquals("masajes-basico", e.plan); assertEquals("", e.scheduledPlan)
        assertEquals(3, server.control.activeDeviceCount(s.biz))
        assertTrue(mailer.sent.any { "Tu plan cambió a Masajes Esencial" in it.second })
    }

    @Test
    fun siPagaSuPlanLaBajadaSeCorreYSePuedeCancelar() = testApplication {
        val c = api()
        val s = c.business(plan = "spa")
        val now = System.currentTimeMillis()
        paid(s.biz, localNoon(now, 10))
        assertEquals(HttpStatusCode.OK, c.change(s, "masajes-basico").status)
        // Pagó otra vez su plan de ahora (el panel o la renovación): la bajada empieza al final de lo nuevo pagado.
        server.control.setPaidUntil(s.biz, localNoon(now, 40))
        assertEquals(localNoon(now, 40), ent(s.biz).scheduledFrom)
        assertEquals(0, server.planChanges.applyDue(localNoon(now, 10)))
        assertEquals("spa", ent(s.biz).plan)
        // Cancelar.
        val cancel = c.postJson("/v1/cobro/cambio/cancelar", "{}", s.token, s.user)
        assertEquals(HttpStatusCode.OK, cancel.status, cancel.bodyAsText())
        assertEquals("", cancel.body<Entitlements>().scheduledPlan)
        assertEquals(0, server.planChanges.applyDue(localNoon(now, 41)))
        assertEquals("spa", ent(s.biz).plan)
        assertEquals(HttpStatusCode.NotFound, c.postJson("/v1/cobro/cambio/cancelar", "{}", s.token, s.user).status)
        // El panel cambia el plan: una bajada programada se olvida.
        c.change(s, "masajes-basico")
        server.control.setPlan(s.biz, "masajes-pro")
        assertEquals("", ent(s.biz).scheduledPlan)
    }

    @Test
    fun enLaPruebaGratisCambiaYaSinPagar() = testApplication {
        val c = api()
        val s = c.business()
        val trial = server.control.subscription(s.biz)!!.trialUntil
        val q = c.quote(s, "masajes-pro")
        assertEquals(PlanChanges.TRIAL, q.kind); assertEquals(0, q.toPay); assertEquals(trial, q.until)
        val r: PlanChangeResult = c.change(s, "masajes-pro").body()
        assertTrue(r.done, r.message)
        val e = ent(s.biz)
        assertEquals("masajes-pro", e.plan); assertEquals("TRIAL", e.state)
        assertTrue("facturacion" in e.modules)
        assertEquals(trial, server.control.subscription(s.biz)!!.trialUntil)
        // Bajar en la prueba también es ya (no hay nada pagado que esperar).
        assertEquals(PlanChanges.TRIAL, c.quote(s, "masajes-basico").kind)
        c.change(s, "masajes-basico")
        assertEquals("masajes-basico", ent(s.biz).plan)
        assertFalse("facturacion" in ent(s.biz).modules)
        assertTrue(server.control.paymentsOf(s.biz).isEmpty())
    }

    @Test
    fun vencidoBajarEsComoSubirEmpiezaHoyYSePaga() = testApplication {
        val c = api()
        val s = c.business(plan = "spa")
        val now = System.currentTimeMillis()
        paid(s.biz, now - 10 * day)
        val q = c.quote(s, "masajes-basico")
        assertEquals(PlanChanges.UP, q.kind)
        assertEquals(0, q.credit); assertEquals(100_000, q.toPay)
        near(PlanChanges.plus(now, 1), q.until)
        // Vence hoy (sin días que queden): también se paga y empieza hoy.
        paid(s.biz, now + 60_000)
        assertEquals(PlanChanges.UP, c.quote(s, "masajes-basico").kind)
    }

    @Test
    fun transferenciaAprobadaEnElPanelCambiaElPlan() = testApplication {
        val c = api()
        val s = c.business()
        val now = System.currentTimeMillis()
        paid(s.biz, localNoon(now, 18))
        c.paypalOn()
        val r: PlanChangeResult = c.change(s, "spa", 1, "transferencia", photo).also { assertEquals(HttpStatusCode.OK, it.status, it.bodyAsText()) }.body()
        assertEquals(139_000, r.payment!!.amount); assertEquals("spa", r.payment!!.changeTo); assertEquals("pendiente", r.payment!!.state)
        assertEquals("masajes-basico", ent(s.biz).plan)
        // El panel lo ve como "Cambio a …" (lleva el plan al que cambia).
        val adm = c.get("/admin/v1/cobros") { header("Authorization", "Bearer $adminToken") }.body<AdminBilling>()
        assertEquals("spa", adm.pending.single().changeTo)
        val ok = c.postJson("/admin/v1/cobros/${r.payment!!.id}/aprobar", "", adminToken)
        assertEquals(HttpStatusCode.OK, ok.status, ok.bodyAsText())
        assertEquals("spa", ent(s.biz).plan)
        val until = server.control.subscription(s.biz)!!.paidUntil
        near(PlanChanges.plus(System.currentTimeMillis(), 1), until)
        // Dos clics en Aprobar: nada cambia.
        c.postJson("/admin/v1/cobros/${r.payment!!.id}/aprobar", "", adminToken)
        assertEquals(until, server.control.subscription(s.biz)!!.paidUntil)
        // Sin foto no se manda.
        assertEquals(HttpStatusCode.BadRequest, c.change(s, "masajes-pro", 1, "transferencia").status)
    }

    @Test
    fun dosPagosDelMismoCambioNoSePierdeElSegundo() = testApplication {
        val c = api()
        val s = c.business()
        val now = System.currentTimeMillis()
        paid(s.biz, localNoon(now, 18))
        c.paypalOn()
        var usd = 0L
        fakePaypal { usd }
        val r1: PlanChangeResult = c.change(s, "spa", 1, "paypal").body()
        val r2: PlanChangeResult = c.change(s, "spa", 1, "paypal").body()
        usd = server.control.payment(r1.paymentId)!!.usd
        c.payPaypal(r1.url)
        val first = server.control.subscription(s.biz)!!.paidUntil!!
        c.payPaypal(r2.url)
        // El segundo ya no es un cambio (ya tiene ese plan): se suma al final, como un pago normal.
        near(PlanChanges.plus(first, 1), server.control.subscription(s.biz)!!.paidUntil)
        assertEquals("spa", ent(s.biz).plan)
    }

    @Test
    fun renovacionAutomaticaCobraElPrecioDelPlanNuevo() = testApplication {
        val c = api()
        val s = c.business(plan = "spa")
        val cert = Files.createTempFile("azul", ".p12").toFile().apply { writeText("certificado de prueba") }
        server.billing.env = mapOf("AZUL_MERCHANT_ID" to "39038540035", "AZUL_AUTH_KEY" to "k", "AZUL_AUTH1" to "uno", "AZUL_AUTH2" to "dos", "AZUL_CERT" to cert.path)::get
        server.control.setSetting("cobro.tarjetaProv", Payments.AZUL)
        val amounts = mutableListOf<String>()
        val j = Json { ignoreUnknownKeys = true }
        server.pay.azulHttp = { _, url, body, _ ->
            val m = j.parseToJsonElement(body).jsonObject.mapValues { it.value.jsonPrimitive.content }
            if (url.endsWith("?VerifyPayment")) 200 to """{"Found":false}"""
            else { synchronized(amounts) { amounts += m["Amount"]!! }
                200 to """{"ResponseCode":"ISO8583","IsoCode":"00","ResponseMessage":"APROBADA","AuthorizationCode":"AU1","AzulOrderId":"777","CardNumber":"411111******4021"}""" }
        }
        val now = System.currentTimeMillis()
        paid(s.biz, localNoon(now, 10))
        server.autoRenew.store(s.biz, Payments.AZUL, VaultCard("734016F2-00E5-4611-948C-8179FB2B8C74", "Visa", "4021", "202812"), 1, "10.0.0.12", AutoRenew.consentText(1))
        assertEquals(HttpStatusCode.OK, c.change(s, "masajes-basico").status)
        // Mi plan ya dice el próximo cobro con el precio del Básico.
        assertEquals(100_000, server.autoRenew.info(s.biz)!!.nextAmount)
        // Vence hoy: la bajada entra antes del cobro y se cobra el Básico.
        server.control.setPaidUntil(s.biz, now - 3_600_000L)
        server.autoRenew.run(now)
        assertEquals(listOf("100000"), amounts)
        val e = ent(s.biz)
        assertEquals("masajes-basico", e.plan); assertEquals("ACTIVE", e.state); assertEquals("", e.scheduledPlan)
    }

    @Test
    fun losModulosDelPlanNuevoSeEncienden() = testApplication {
        val c = api()
        // Un plan general con Centro de masajes (lo arma el panel).
        server.control.createPlan("negocio-masajes", "Negocio con masajes")
        server.control.setPlanModule("negocio-masajes", Modules.SPA, true)
        server.control.setPlanPrices("negocio-masajes", 250_000, 2_500_000)
        server.control.setPlanInfo("negocio-masajes", "Negocio con masajes", "", true)
        val s = c.business("colmado@bladi.com", plan = "", type = "COLMADO")
        val repo = server.tenants.repo(s.biz)
        assertFalse(repo.currentSettings().modSpa)
        assertTrue(c.plans(s).plans.any { it.id == "negocio-masajes" })
        val r: PlanChangeResult = c.change(s, "negocio-masajes").body()
        assertTrue(r.done, r.message)
        assertTrue(Modules.SPA in ent(s.biz).modules)
        assertTrue(repo.currentSettings().modSpa)
    }

    @Test
    fun soloElDuenoOUnAdministradorYNoSiEstaSuspendidoPorOtraRazon() = testApplication {
        val c = api()
        val s = c.business()
        val sellerId = c.postJson("/v1/operaciones", OpRequest(Secure.token(8), Op.SaveUser(null, "Pedro", Crypto.pinHash("5678"), Roles.SELLER, true)), s.token, s.user)
            .body<ApiResponse>().result.jsonPrimitive.long
        val st: UserTokenResponse = c.postJson("/v1/sesion/usuario", UserLoginRequest(sellerId, "5678"), s.token).body()
        assertEquals(HttpStatusCode.Forbidden, c.get("/v1/cobro/planes") { header("Authorization", "Bearer ${s.token}"); header("X-Usuario", st.token) }.status)
        assertEquals(HttpStatusCode.Forbidden, c.postJson("/v1/cobro/cambiar", PlanChangeRequest("masajes-pro"), s.token, st.token).status)
        assertEquals("masajes-basico", ent(s.biz).plan)

        c.postJson("/admin/v1/negocios/${s.biz}/suspender", Suspend(true, Suspension.OTHER), adminToken)
        assertTrue(c.plans(s).blocked.isNotBlank())
        val no = c.change(s, "masajes-pro")
        assertEquals(HttpStatusCode.Forbidden, no.status)
        assertTrue("Escríbenos" in no.bodyAsText())
        assertEquals("masajes-basico", ent(s.biz).plan)
    }

    @Test
    fun pagarElMismoPlanSigueIgualQueAntes() = testApplication {
        val c = api()
        val s = c.business(plan = "spa")
        val now = System.currentTimeMillis()
        val until = localNoon(now, 10)
        paid(s.biz, until)
        c.paypalOn()
        var usd = 0L
        fakePaypal { usd }
        val q = c.quote(s, "spa")
        assertEquals(PlanChanges.SAME, q.kind); assertEquals(server.billing.amount(s.biz, 1), q.toPay)
        // Desde la pantalla de cambiar, el mismo plan es "Pagar el plan": un pago normal que se suma al final.
        val r: PlanChangeResult = c.change(s, "spa", 1, "paypal").body()
        val p = server.control.payment(r.paymentId)!!
        assertEquals("", p.changeTo); assertEquals(199_000, p.amount)
        usd = p.usd
        c.payPaypal(r.url)
        near(PlanChanges.plus(until, 1), server.control.subscription(s.biz)!!.paidUntil)
        // Y "Pagar el plan" de siempre, igual que antes.
        val pp: PlanPayStart = c.postJson("/v1/cobro/en-linea", PlanPayRequest(1, "paypal"), s.token, s.user).body()
        assertEquals("", server.control.payment(pp.paymentId)!!.changeTo)
        assertEquals(199_000, server.control.payment(pp.paymentId)!!.amount)
    }

    @Test
    fun planesSinPrecioYTiposSinPlanes() = testApplication {
        val c = api()
        val s = c.business()
        // Un plan sin precio no se ofrece ni se puede cotizar.
        server.control.setPlanPrices("masajes-pro", 0, 0)
        assertFalse(c.plans(s).plans.any { it.id == "masajes-pro" })
        assertEquals(HttpStatusCode.BadRequest, c.postJson("/v1/cobro/cotizar", PlanChangeRequest("masajes-pro"), s.token, s.user).status)
        // Un plan de otro tipo, tampoco.
        assertEquals(HttpStatusCode.BadRequest, c.postJson("/v1/cobro/cotizar", PlanChangeRequest("farmacia"), s.token, s.user).status)
        // El panel ocultó todos los de masajes: se ofrecen los generales y el suyo sigue saliendo como "El tuyo".
        for (id in listOf("masajes-basico", "spa", "masajes-pro")) server.control.setPlanInfo(id, server.control.plan(id)!!.name, "", false)
        val v = c.plans(s)
        assertEquals("masajes-basico", v.plans.first().id); assertTrue(v.plans.first().current)
        assertTrue(v.plans.drop(1).all { server.control.plan(it.id)!!.kind == PlanKinds.GENERAL })
        assertTrue(v.plans.size > 1)
    }
}
