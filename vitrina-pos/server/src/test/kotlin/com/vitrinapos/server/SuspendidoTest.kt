package com.vitrinapos.server

import com.vitrinapos.data.Op
import com.vitrinapos.data.Payments
import com.vitrinapos.net.BillingView
import com.vitrinapos.net.DeviceCredentials
import com.vitrinapos.net.Entitlements
import com.vitrinapos.net.OpRequest
import com.vitrinapos.net.PlanPayRequest
import com.vitrinapos.net.PlanPayStart
import com.vitrinapos.net.SignupRequest
import com.vitrinapos.net.TokenRequest
import com.vitrinapos.net.TokenResponse
import com.vitrinapos.net.TransferRequest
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
 * Negocio suspendido (maqueta aprobada): el panel suspende con la razón (falta de pago u otra); suspendido por falta de pago
 * el dueño paga desde la app (PayPal, transferencia aprobada en el panel o el cobro automático) y se reactiva solo, con
 * "Reactivado al pagar" en el registro; por otra razón no puede ni empezar a pagar.
 */
class SuspendidoTest {
    private val baseUrl = System.getenv("TEST_DATABASE_URL")!!
    private lateinit var dbName: String
    private lateinit var server: VitrinaServer
    private val adminToken = "admin-" + Secure.token(16)
    private val day = 86_400_000L

    @BeforeTest
    fun setUp() {
        dbName = "vt_" + Secure.digits(10)
        DriverManager.getConnection(baseUrl).use { it.createStatement().execute("CREATE DATABASE $dbName") }
        val url = baseUrl.replace(Regex("/[A-Za-z0-9_]+\\?"), "/$dbName?")
        val cfg = Config(url, Files.createTempDirectory("negocios").toFile(), Secure.bytes(32), Secure.bytes(32), adminToken)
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
        return createClient { install(ContentNegotiation) { json(json) }; followRedirects = false }
    }

    private suspend inline fun <reified T> HttpClient.postJson(path: String, body: T, token: String? = null, user: String? = null): HttpResponse =
        post(path) {
            contentType(ContentType.Application.Json); setBody(body)
            header("X-Forwarded-For", "10.0.0.9")
            token?.let { header("Authorization", "Bearer $it") }
            user?.let { header("X-Usuario", it) }
        }

    private class Session(val biz: Long, val token: String, val user: String)

    private suspend fun HttpClient.business(email: String = "spa@armonia.com", name: String = "Spa Armonía"): Session {
        val c: DeviceCredentials = postJson("/v1/cuentas", SignupRequest(email, "Mostrador2026", "Daniela", name, "SPA", "1234", "Caja 1", "Android")).body()
        val t: TokenResponse = postJson("/v1/sesion/ficha", TokenRequest(c.deviceId, c.deviceSecret)).body()
        val admin = server.tenants.repo(c.businessId).db.appUserQueries.selectAll().executeAsList().single()
        val u: UserTokenResponse = postJson("/v1/sesion/usuario", UserLoginRequest(admin.id, "1234"), t.token).body()
        return Session(c.businessId, t.token, u.token)
    }

    private suspend fun HttpClient.view(s: Session): BillingView = get("/v1/cobro") { header("Authorization", "Bearer ${s.token}"); header("X-Usuario", s.user) }.body()
    private suspend fun HttpClient.suspend(s: Session, reason: String?): Entitlements =
        (if (reason == null) postJson("/admin/v1/negocios/${s.biz}/suspender", mapOf("suspended" to true), adminToken)
        else postJson("/admin/v1/negocios/${s.biz}/suspender", Suspend(true, reason), adminToken)).also { assertEquals(HttpStatusCode.OK, it.status, it.bodyAsText()) }.body()
    private suspend fun HttpClient.admins(): List<AdminBusiness> = get("/admin/v1/negocios") { header("Authorization", "Bearer $adminToken") }.body()
    private suspend fun HttpClient.activity(): List<AdminLogEntry> = get("/admin/v1/actividad") { header("Authorization", "Bearer $adminToken") }.body()
    private fun path(url: String) = "/" + url.substringAfter("://").substringAfter('/')

    /** El plan venció hace [daysAgo] días (sin prueba encima). */
    private fun expired(biz: Long, daysAgo: Int = 10) {
        DriverManager.getConnection(baseUrl.replace(Regex("/[A-Za-z0-9_]+\\?"), "/$dbName?")).use {
            it.createStatement().execute("UPDATE suscripcion SET prueba_hasta = NULL WHERE negocio_id = $biz")
        }
        server.control.setPaidUntil(biz, System.currentTimeMillis() - daysAgo * day)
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

    @Test
    fun suspenderConRazonYLaListaDelPanel() = testApplication {
        val c = api()
        val s = c.business()
        // Por falta de pago: la app recibe la razón y desde cuándo.
        val e = c.suspend(s, Suspension.PAY)
        assertEquals("SUSPENDED", e.state)
        assertEquals("pago", e.suspendedReason)
        assertNotNull(e.suspendedSince)
        assertEquals("pago", c.view(s).entitlements!!.suspendedReason)
        val row = c.admins().single { it.id == s.biz }
        assertEquals("pago", row.suspendedReason)
        assertNotNull(row.suspendedSince)
        assertEquals("Suspendió Spa Armonía", c.activity().first().text)
        assertEquals("por falta de pago", c.activity().first().sub)

        // Reactivar sigue igual: sin razón ni fecha.
        val r: Entitlements = c.postJson("/admin/v1/negocios/${s.biz}/suspender", Suspend(false), adminToken).body()
        assertEquals("", r.suspendedReason)
        assertNull(r.suspendedSince)
        assertEquals("", c.admins().single { it.id == s.biz }.suspendedReason)

        // Sin razón (como un panel de antes) queda como "otra".
        assertEquals("otra", c.suspend(s, null).suspendedReason)
        assertEquals("por otra razón", c.activity().first().sub)
        // Desde cuándo, también con lo anotado en el panel.
        assertNotNull(PanelActivity.suspendedSince(server.control.adminActivity())[s.biz])
    }

    @Test
    fun elPagoRegistradoEnElPanelReactivaYVenderDiceComoSeguir() = testApplication {
        val c = api()
        val s = c.business()
        c.suspend(s, Suspension.PAY)
        // Vender estando suspendido por falta de pago: el mensaje dice cómo seguir.
        val sale = c.postJson("/v1/operaciones", OpRequest(Secure.token(8), Op.SaveClient(null, "Laura", "8095550142", "", "", "", "")), s.token, s.user)
        assertEquals(HttpStatusCode.PaymentRequired, sale.status)
        assertTrue("paga en Mi plan para reactivarlo" in sale.bodyAsText(), sale.bodyAsText())
        // Registrar el pago a mano en el panel también lo reactiva (como uno en línea).
        server.control.registerPayment(s.biz, server.control.subscription(s.biz)!!.planId, 12, 990_000, System.currentTimeMillis() + 365 * day)
        server.control.forgetCache()
        assertEquals(false, server.control.business(s.biz)!!.suspended)
        // Por otra razón, no: solo se reactiva a mano.
        c.suspend(s, Suspension.OTHER)
        server.control.registerPayment(s.biz, server.control.subscription(s.biz)!!.planId, 1, 99_000, System.currentTimeMillis() + 400 * day)
        server.control.forgetCache()
        assertEquals(true, server.control.business(s.biz)!!.suspended)
    }

    @Test
    fun losQueYaEstabanSuspendidosQuedanComoOtraRazon() = testApplication {
        // Así quedan con la migración: suspendido sin razón → "otra", con la fecha de su última suspensión en el panel.
        val id = api().business("viejo@tienda.com", "Tienda Vieja").biz
        DriverManager.getConnection(baseUrl.replace(Regex("/[A-Za-z0-9_]+\\?"), "/$dbName?")).use { cn ->
            cn.createStatement().execute("UPDATE negocio SET suspendido = TRUE, suspendido_razon = '', suspendido_desde = NULL WHERE id = $id")
            cn.createStatement().execute("INSERT INTO admin_actividad(accion, detalle, creado) VALUES ('Suspendió', 'negocio $id', now() - interval '3 days')")
            cn.createStatement().execute(javaClass.getResource("/db/V29__suspension_razon.sql")!!.readText())
        }
        server.control.forgetCache()
        val b = server.control.business(id)!!
        assertTrue(b.suspended)
        assertEquals("otra", b.suspendedReason)
        assertTrue(b.suspendedSince!! < System.currentTimeMillis() - 2 * day)
        assertEquals("otra", server.entitlements(id).suspendedReason)
    }

    @Test
    fun pagarConPaypalReactivaSoloSiEsPorFaltaDePago() = testApplication {
        val c = api()
        val s = c.business()
        expired(s.biz)
        c.postJson("/admin/v1/cobros/ajustes", BillingSettings(card = false, paypalOn = true, rate = 5935), adminToken)
        var usd = 0L
        fakePaypal { usd }
        c.suspend(s, Suspension.PAY)
        // Suspendido por falta de pago: sí puede empezar a pagar.
        val start = c.postJson("/v1/cobro/en-linea", PlanPayRequest(1, "paypal"), s.token, s.user)
        assertEquals(HttpStatusCode.OK, start.status, start.bodyAsText())
        val pp: PlanPayStart = start.body()
        usd = server.control.payment(pp.paymentId)!!.usd
        val p = path(pp.url)
        c.get(p)
        c.submitForm("$p/ir", parameters { })
        val done = c.get("$p/vuelta?token=ORD1&PayerID=X").bodyAsText()
        assertTrue("¡Pago recibido!" in done && "Tu negocio se reactivó y está pagado hasta el" in done, done)
        server.control.forgetCache()
        // Se quitó la suspensión sola y quedó en el registro del panel.
        val e = server.entitlements(s.biz)
        assertEquals("ACTIVE", e.state)
        assertEquals("", e.suspendedReason)
        assertFalse(server.control.business(s.biz)!!.suspended)
        val pay = server.control.payment(pp.paymentId)!!
        assertEquals("aprobado", pay.state)
        assertTrue(Suspension.reactivated(pay.note), pay.note)
        val log = c.activity().first()
        assertEquals(Suspension.LOG, log.action)
        assertEquals("Spa Armonía se reactivó al pagar", log.text)
        assertTrue("pago n.º ${pp.paymentId}" in log.sub, log.sub)
        // El panel ya no lo cuenta como suspendido.
        assertNull(PanelActivity.suspendedSince(server.control.adminActivity())[s.biz])
        // Volver a abrir la página dice lo mismo.
        assertTrue("Tu negocio se reactivó" in c.get("$p/vuelta?token=ORD1").bodyAsText())

        // Por otra razón: ni siquiera puede empezar a pagar (ni por transferencia).
        val other = c.business("otra@tienda.com", "Tienda Otra")
        expired(other.biz)
        c.postJson("/admin/v1/cobros/ajustes", BillingSettings(accounts = "Banco Popular · 123", card = false, paypalOn = true, rate = 5935), adminToken)
        c.suspend(other, Suspension.OTHER)
        val no = c.postJson("/v1/cobro/en-linea", PlanPayRequest(1, "paypal"), other.token, other.user)
        assertEquals(HttpStatusCode.Forbidden, no.status)
        assertTrue("Escríbenos" in no.bodyAsText(), no.bodyAsText())
        val photo = java.util.Base64.getEncoder().encodeToString(ByteArray(5_000) { it.toByte() }.also { it[0] = 0xFF.toByte(); it[1] = 0xD8.toByte(); it[2] = 0xFF.toByte() })
        assertEquals(HttpStatusCode.Forbidden, c.postJson("/v1/cobro/transferencia", TransferRequest(1, "123", photo), other.token, other.user).status)
        assertTrue(server.control.paymentsOf(other.biz).isEmpty())
        assertEquals("SUSPENDED", server.entitlements(other.biz).state)
    }

    @Test
    fun transferenciaAprobadaEnElPanelReactiva() = testApplication {
        val c = api()
        val s = c.business()
        expired(s.biz)
        c.postJson("/admin/v1/cobros/ajustes", BillingSettings(accounts = "Banco Popular · 123", card = false, paypalOn = false), adminToken)
        c.suspend(s, Suspension.PAY)
        val photo = java.util.Base64.getEncoder().encodeToString(ByteArray(5_000) { it.toByte() }.also { it[0] = 0xFF.toByte(); it[1] = 0xD8.toByte(); it[2] = 0xFF.toByte() })
        val sent = c.postJson("/v1/cobro/transferencia", TransferRequest(1, "88123", photo), s.token, s.user)
        assertEquals(HttpStatusCode.OK, sent.status, sent.bodyAsText())
        val id = server.control.paymentsOf(s.biz).single().id
        // Mientras se revisa el comprobante sigue suspendido.
        assertEquals("SUSPENDED", server.entitlements(s.biz).state)
        val ok = c.postJson("/admin/v1/cobros/$id/aprobar", "", adminToken)
        assertEquals(HttpStatusCode.OK, ok.status, ok.bodyAsText())
        server.control.forgetCache()
        assertEquals("ACTIVE", server.entitlements(s.biz).state)
        assertTrue(Suspension.reactivated(server.control.payment(id)!!.note))
        assertTrue(c.activity().any { it.action == Suspension.LOG })

        // Por otra razón: si el panel aprueba un pago (de antes de suspenderlo), se extiende el plan pero NO se reactiva.
        val other = c.business("otra2@tienda.com", "Tienda Otra")
        expired(other.biz)
        c.postJson("/v1/cobro/transferencia", TransferRequest(1, "99", photo), other.token, other.user)
        val id2 = server.control.paymentsOf(other.biz).single().id
        c.suspend(other, Suspension.OTHER)
        c.postJson("/admin/v1/cobros/$id2/aprobar", "", adminToken)
        server.control.forgetCache()
        assertEquals("aprobado", server.control.payment(id2)!!.state)
        assertEquals("SUSPENDED", server.entitlements(other.biz).state)
        assertFalse(Suspension.reactivated(server.control.payment(id2)!!.note))
        assertEquals(1, c.activity().count { it.action == Suspension.LOG })
    }

    @Test
    fun renovacionAutomaticaReactiva() = testApplication {
        val c = api()
        val s = c.business()
        val cert = Files.createTempFile("azul", ".p12").toFile().apply { writeText("certificado de prueba") }
        server.billing.env = mapOf("AZUL_MERCHANT_ID" to "39038540035", "AZUL_AUTH_KEY" to "k", "AZUL_AUTH1" to "uno", "AZUL_AUTH2" to "dos", "AZUL_CERT" to cert.path)::get
        server.control.setSetting("cobro.tarjetaProv", Payments.AZUL)
        val sales = mutableListOf<String>()
        val j = Json { ignoreUnknownKeys = true }
        server.pay.azulHttp = { _, url, body, _ ->
            val m = j.parseToJsonElement(body).jsonObject.mapValues { it.value.jsonPrimitive.content }
            if (url.endsWith("?VerifyPayment")) 200 to """{"Found":false}"""
            else { synchronized(sales) { sales += m["CustomOrderId"]!! }
                200 to """{"ResponseCode":"ISO8583","IsoCode":"00","ResponseMessage":"APROBADA","AuthorizationCode":"AU1","AzulOrderId":"777","CardNumber":"411111******4021"}""" }
        }
        // Vence hoy con la tarjeta guardada, y está suspendido por falta de pago: el cobro del día sí se hace y lo reactiva.
        val now = System.currentTimeMillis()
        expired(s.biz, 0)
        server.control.setPaidUntil(s.biz, now - 3_600_000L)
        server.autoRenew.store(s.biz, Payments.AZUL, VaultCard("734016F2-00E5-4611-948C-8179FB2B8C74", "Visa", "4021", "202812"), 1, "10.0.0.9", AutoRenew.consentText(1))
        c.suspend(s, Suspension.PAY)
        server.autoRenew.run(now)
        assertEquals(1, sales.size)
        server.control.forgetCache()
        assertEquals("ACTIVE", server.entitlements(s.biz).state)
        assertTrue(c.view(s).payments.first().let { it.auto && it.state == "aprobado" })
        assertTrue(c.activity().any { it.action == Suspension.LOG })

        // Suspendido por otra razón: el cobro automático no se hace.
        val other = c.business("otra3@tienda.com", "Tienda Otra")
        expired(other.biz, 0)
        server.control.setPaidUntil(other.biz, now - 3_600_000L)
        server.autoRenew.store(other.biz, Payments.AZUL, VaultCard("834016F2-00E5-4611-948C-8179FB2B8C74", "Visa", "4021", "202812"), 1, "10.0.0.9", AutoRenew.consentText(1))
        c.suspend(other, Suspension.OTHER)
        server.autoRenew.run(now)
        assertEquals(1, sales.size)
        assertEquals("SUSPENDED", server.entitlements(other.biz).state)
    }
}
