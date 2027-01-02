package com.vitrinapos.server

import com.vitrinapos.data.Payments
import com.vitrinapos.net.AutoRenewSwitch
import com.vitrinapos.net.BillingView
import com.vitrinapos.net.DeviceCredentials
import com.vitrinapos.net.PlanPayRequest
import com.vitrinapos.net.PlanPayStart
import com.vitrinapos.net.SignupRequest
import com.vitrinapos.net.TokenRequest
import com.vitrinapos.net.TokenResponse
import com.vitrinapos.net.UserLoginRequest
import com.vitrinapos.net.UserTokenResponse
import com.vitrinapos.data.Op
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
import java.time.ZonedDateTime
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
 * Renovación automática del plan (Cobros 2 · A): guardar la tarjeta al pagar (Azul, PayPal y práctica), cobrar el día que vence
 * una sola vez, consultar antes de reintentar, reintentos a los 2 y 4 días, tarjeta vencida, interruptor del panel y quitar la tarjeta.
 * Azul y PayPal se simulan con las respuestas que describe su documentación.
 */
class RenovacionesTest {
    private val baseUrl = System.getenv("TEST_DATABASE_URL")!!
    private lateinit var dbName: String
    private lateinit var server: VitrinaServer
    private lateinit var mailer: LogMailer
    private val adminToken = "admin-" + Secure.token(16)
    private val authKey = "clave-secreta-azul"
    private val day = 86_400_000L

    @BeforeTest
    fun setUp() {
        dbName = "vt_" + Secure.digits(10)
        DriverManager.getConnection(baseUrl).use { it.createStatement().execute("CREATE DATABASE $dbName") }
        val url = baseUrl.replace(Regex("/[A-Za-z0-9_]+\\?"), "/$dbName?")
        val cfg = Config(url, Files.createTempDirectory("negocios").toFile(), Secure.bytes(32), Secure.bytes(32), adminToken)
        mailer = LogMailer()
        server = VitrinaServer(cfg, ControlStore(url), Tenants(cfg.dataDir, cfg.masterKey), mailer)
        // Claves de Vitrina POS en Azul: Página de Pago y, para cobrar solo, el API (Auth1, Auth2 y el certificado).
        val cert = Files.createTempFile("azul", ".p12").toFile().apply { writeText("certificado de prueba") }
        server.billing.env = mapOf("AZUL_MERCHANT_ID" to "39038540035", "AZUL_AUTH_KEY" to authKey, "AZUL_AUTH1" to "uno", "AZUL_AUTH2" to "dos",
            "AZUL_CERT" to cert.path, "PAYPAL_CLIENT_ID" to "id", "PAYPAL_SECRET" to "secreto")::get
        server.control.setSetting("cobro.tarjetaProv", Payments.AZUL)
        server.control.setSetting("cobro.tasa", "5935")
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

    private suspend fun HttpClient.business(): Session {
        val c: DeviceCredentials = postJson("/v1/cuentas", SignupRequest("renueva@bladi.com", "Mostrador2026", "Bladimir", "Colmado La Esquina", "COLMADO", "1234", "Caja 1", "Android")).body()
        val t: TokenResponse = postJson("/v1/sesion/ficha", TokenRequest(c.deviceId, c.deviceSecret)).body()
        val admin = server.tenants.repo(c.businessId).db.appUserQueries.selectAll().executeAsList().single()
        val u: UserTokenResponse = postJson("/v1/sesion/usuario", UserLoginRequest(admin.id, "1234"), t.token).body()
        return Session(c.businessId, t.token, u.token)
    }

    private suspend fun HttpClient.view(s: Session): BillingView = get("/v1/cobro") { header("Authorization", "Bearer ${s.token}"); header("X-Usuario", s.user) }.body()
    private fun path(url: String) = "/" + url.substringAfter("://").substringAfter('/')
    private fun hidden(html: String, name: String) = Regex("name=\"$name\" value=\"([^\"]*)\"").find(html)?.groupValues?.get(1)
    private fun mails(subject: String) = mailer.sent.filter { subject in it.second }

    /** Respuesta firmada de la Página de Pago de Azul (la firma NO lleva los campos de DataVault, como dice su documentación). */
    private fun azulApproved(order: String, amount: Long, vault: Boolean): Map<String, String> {
        val p = linkedMapOf("OrderNumber" to order, "Amount" to amount.toString(), "AuthorizationCode" to "OK1234", "DateTime" to "20261205101500", "ResponseCode" to "ISO8583",
            "IsoCode" to "00", "ResponseMessage" to "APROBADA", "ErrorDescription" to "", "RRN" to "123456789012")
        p["AuthHash"] = PayEngine.hmac512(authKey, (p.values.joinToString("") + authKey).toByteArray(Charsets.UTF_16LE))
        p["CardNumber"] = "411111******4021"; p["AzulOrderId"] = "44556677"
        if (vault) { p["DataVaultToken"] = "734016F2-00E5-4611-948C-8179FB2B8C74"; p["DataVaultExpiration"] = "202812"; p["DataVaultBrand"] = "VISA" }
        return p
    }
    private fun query(m: Map<String, String>) = m.entries.joinToString("&") { "${it.key}=${java.net.URLEncoder.encode(it.value, "UTF-8")}" }

    /** Azul simulado (API JSON de Webservices): venta con token, VerifyPayment y ProcessDatavault. */
    private class FakeAzul {
        val sales = mutableListOf<Map<String, String>>()
        val charged = HashMap<String, Long>()
        val deleted = mutableListOf<String>()
        val headers = mutableListOf<Map<String, String>>()
        var iso = "00"
        var timeout = false
        var verifyDown = false
        var slowMs = 0L
        /** La venta nunca llega al banco (se corta antes): no se cobra. */
        var lost = false
        val j = Json { ignoreUnknownKeys = true }
        fun handler(): (PayEngine.AzulApiKeys, String, String, Map<String, String>) -> Pair<Int, String> = { _, url, body, h ->
            synchronized(this) { headers += h }
            val m = j.parseToJsonElement(body).jsonObject.mapValues { it.value.jsonPrimitive.content }
            when {
                url.endsWith("?VerifyPayment") -> {
                    if (verifyDown) throw java.io.IOException("sin respuesta")
                    val a = synchronized(this) { charged[m["CustomOrderId"]] }
                    200 to (if (a == null) """{"Found":false}""" else """{"Found":true,"ResponseCode":"ISO8583","IsoCode":"00","Amount":"$a","AuthorizationCode":"AU1","AzulOrderId":"777","CardNumber":"411111******4021"}""")
                }
                url.endsWith("?ProcessDatavault") -> { synchronized(this) { deleted += m["DataVaultToken"]!! }; 200 to """{"IsoCode":"00","ResponseMessage":"APROBADA"}""" }
                else -> {
                    assertEquals("", m["CardNumber"]); assertEquals("Sale", m["TrxType"]); assertEquals(m["OrderNumber"], m["CustomOrderId"])
                    if (slowMs > 0) Thread.sleep(slowMs)
                    synchronized(this) { sales += m; if (iso == "00" && !lost) charged[m["CustomOrderId"]!!] = m["Amount"]!!.toLong() }
                    if (lost) throw java.io.IOException("no llegó")
                    if (timeout) throw java.net.http.HttpTimeoutException("se cortó")
                    200 to (if (iso == "00") """{"ResponseCode":"ISO8583","IsoCode":"00","ResponseMessage":"APROBADA","AuthorizationCode":"AU1","AzulOrderId":"777","CardNumber":"411111******4021"}"""
                        else """{"ResponseCode":"ISO8583","IsoCode":"$iso","ResponseMessage":"DECLINADA","ErrorDescription":""}""")
                }
            }
        }
    }

    private fun localNoon(ms: Long, plusDays: Int) =
        java.time.Instant.ofEpochMilli(ms).atZone(Tenants.ZONE).toLocalDate().plusDays(plusDays.toLong()).atTime(12, 0).atZone(Tenants.ZONE).toInstant().toEpochMilli()

    private fun db() = DriverManager.getConnection(baseUrl.replace(Regex("/[A-Za-z0-9_]+\\?"), "/$dbName?"))

    /** El plan vence en [until] (sin prueba gratis encima). */
    private fun paidUntil(biz: Long, until: Long) {
        db().use { it.createStatement().execute("UPDATE suscripcion SET prueba_hasta = NULL WHERE negocio_id = $biz") }
        server.control.setPaidUntil(biz, until)
        server.control.forgetCache()
    }

    /** Negocio con su tarjeta de Azul guardada y el plan venciendo en [until]. */
    private fun withCard(biz: Long, until: Long, expires: String = "202812", provider: String = Payments.AZUL, token: String = "734016F2-00E5-4611-948C-8179FB2B8C74") {
        paidUntil(biz, until)
        server.autoRenew.store(biz, provider, VaultCard(token, if (provider == Payments.PAYPAL) "PayPal" else "Visa", if (provider == Payments.PAYPAL) "an••@gmail.com" else "4021", expires), 1,
            "10.0.0.7", AutoRenew.consentText(1))
    }

    @Test
    fun hashDeAzulConSaveToDataVault() {
        val c = PayCreds(Payments.AZUL, PayEngine.TEST, mapOf("merchantId" to "39038540035", "merchantName" to "VITRINA POS", "authKey" to authKey))
        val plain = PayEngine.azulForm(c, "V123", 349_000, "https://x/ok", "https://x/no", "https://x/cancel")
        val saving = PayEngine.azulForm(c, "V123", 349_000, "https://x/ok", "https://x/no", "https://x/cancel", save = true)
        // La documentación de Azul marca SaveToDataVault con HASH = No: la firma es la misma y el campo va aparte.
        assertEquals(plain["AuthHash"], saving["AuthHash"])
        assertEquals("1", saving["SaveToDataVault"])
        assertNull(plain["SaveToDataVault"])
        val text = listOf("MerchantId", "MerchantName", "MerchantType", "CurrencyCode", "OrderNumber", "Amount", "ITBIS", "ApprovedUrl", "DeclinedUrl", "CancelUrl",
            "UseCustomField1", "CustomField1Label", "CustomField1Value", "UseCustomField2", "CustomField2Label", "CustomField2Value").joinToString("") { saving[it]!! } + authKey
        assertEquals(PayEngine.hmac512(authKey, text.toByteArray()), saving["AuthHash"])
        // La respuesta: la firma no lleva DataVaultToken; la clave se toma solo de una respuesta firmada y aprobada.
        val o = PayEngine.azulCheck(c, azulApproved("V123", 349_000, vault = true), "V123", 349_000)
        assertEquals(Payments.APPROVED, o.status)
        assertEquals(VaultCard("734016F2-00E5-4611-948C-8179FB2B8C74", "Visa", "4021", "202812"), o.vault)
        assertEquals("202812", PayEngine.yyyymm("1228"))
        // Guardar sin cobrar (TrxType CREATE): su respuesta se firma con IsoCode…DataVaultBrand y la clave.
        val t = linkedMapOf("IsoCode" to "00", "ResponseMessage" to "APROBADA", "ErrorDescription" to "", "CardNumber" to "554941...8810",
            "DataVaultToken" to "734016F2-00E5-4611-948C-8179FB2B8C74", "DataVaultExpiration" to "202912", "DataVaultBrand" to "MASTERCARD")
        t["AuthHash"] = PayEngine.hmac512(authKey, (t.values.joinToString("") + authKey).toByteArray(Charsets.UTF_16LE))
        val tc = PayEngine.azulTokenCheck(c, t)
        assertEquals(Payments.APPROVED, tc.status)
        assertEquals("Mastercard", tc.vault!!.brand); assertEquals("8810", tc.vault!!.last4)
        assertFalse(PayEngine.azulTokenCheck(c, t + ("DataVaultToken" to "OTRO-TOKEN-0000000000000000000000")).verified)
        val form = PayEngine.azulTokenForm(c, "https://x/ok", "https://x/no", "https://x/cancel")
        assertEquals("CREATE", form["TrxType"]); assertEquals("", form["DataVaultToken"])
        assertTrue(PayEngine.azulTokenPage(PayEngine.TEST).endsWith("/PaymentPage/?Datavault=1"))
    }

    @Test
    fun guardarLaTarjetaAlPagarSoloConLaCasilla() = testApplication {
        val c = api()
        val s = c.business()
        val v = c.view(s)
        assertTrue(v.autoAvailable)
        assertEquals("sin-cobro", v.cardChange)
        assertNull(v.autoRenew)

        // Pagar con tarjeta: primero la página con la casilla marcada y el aviso de que el número lo recibe el banco.
        val start: PlanPayStart = c.postJson("/v1/cobro/en-linea", PlanPayRequest(1, "tarjeta"), s.token, s.user).body()
        val page = c.get(path(start.url)).bodyAsText()
        assertTrue("Guardar la tarjeta y renovar sola cada mes" in page && "checked" in page, page)
        assertTrue("Los números de tu tarjeta los recibe el banco (Azul), no Vitrina POS" in page)
        val go = c.submitForm(path(start.url) + "/ir", parameters { append("guardar", "1") }) { header("X-Forwarded-For", "10.0.0.7") }.bodyAsText()
        assertEquals("1", hidden(go, "SaveToDataVault"))
        val p = server.control.payment(start.paymentId)!!
        val back = c.get(path(start.url) + "/aprobado?" + query(azulApproved(p.order, p.amount, vault = true))).bodyAsText()
        assertTrue("¡Pago recibido!" in back, back)
        val card = server.control.savedCard(s.biz)!!
        assertEquals("Visa", card.brand); assertEquals("4021", card.last4); assertEquals("202812", card.expires)
        assertEquals("10.0.0.7", card.consentIp)
        assertEquals(AutoRenew.consentText(1), card.consentText)
        // La clave del banco se guarda cifrada: no aparece en la base, pero se puede abrir con la llave maestra.
        assertFalse("734016F2" in card.sealedToken)
        db().use { cn ->
            cn.createStatement().executeQuery("SELECT token FROM tarjeta_plan").use { rs -> rs.next(); assertFalse("734016F2" in rs.getString(1)) }
        }
        assertEquals("734016F2-00E5-4611-948C-8179FB2B8C74", server.autoRenew.token(card))
        val v2 = c.view(s)
        assertEquals("12/28", v2.autoRenew!!.expires)
        assertTrue(v2.autoRenew!!.on)

        // Otro pago SIN la casilla: no va SaveToDataVault y, aunque la respuesta traiga una clave, no se guarda nada.
        val s2: PlanPayStart = c.postJson("/v1/cobro/en-linea", PlanPayRequest(1, "tarjeta"), s.token, s.user).body()
        val go2 = c.submitForm(path(s2.url) + "/ir", parameters { }).bodyAsText()
        assertNull(hidden(go2, "SaveToDataVault"))
        val p2 = server.control.payment(s2.paymentId)!!
        val other = azulApproved(p2.order, p2.amount, vault = true).toMutableMap().also { it["DataVaultToken"] = "AAAAAAAA-0000-0000-0000-000000000000" }
        c.get(path(s2.url) + "/aprobado?" + query(other))
        assertEquals("734016F2-00E5-4611-948C-8179FB2B8C74", server.autoRenew.token(server.control.savedCard(s.biz)!!))
    }

    @Test
    fun cobroDelDiaUnaSolaVezAunqueCorraDosVecesOEnParalelo() = testApplication {
        val c = api()
        val s = c.business()
        val azul = FakeAzul().apply { slowMs = 300 }
        server.pay.azulHttp = azul.handler()
        val now = System.currentTimeMillis()
        val until = now - 3_600_000L
        // 3 días antes: el correo "En 3 días se renueva tu plan".
        withCard(s.biz, until + 3 * day)
        server.autoRenew.run(localNoon(until + 3 * day, -3))
        val soon = mails("En 3 días se renueva tu plan").single()
        assertTrue("cobraremos RD$" in soon.third && "Visa ••4021" in soon.third, soon.third)
        // Con la renovación encendida, el aviso normal de "tu plan vence" no se manda.
        assertEquals(0, server.billing.sendReminders(localNoon(until + 3 * day, -3)))
        server.autoRenew.run(localNoon(until + 3 * day, -3))
        assertEquals(1, mails("En 3 días se renueva tu plan").size)

        // El día que vence: dos servidores a la vez (dos revisiones) y después otra vez: un solo cobro y el plan se extiende una vez.
        paidUntil(s.biz, until)
        val amount = server.billing.amount(s.biz, 1)
        val other = AutoRenew(server)
        val go = CountDownLatch(1)
        val ts = listOf(server.autoRenew, other, server.autoRenew).map { a -> thread { go.await(); a.run() } }
        go.countDown(); ts.forEach { it.join() }
        server.autoRenew.run(); other.run()
        assertEquals(1, azul.sales.size)
        assertEquals(amount.toString(), azul.sales.single()["Amount"])
        assertEquals(listOf("uno"), azul.headers.map { it["Auth1"] }.distinct())
        server.control.forgetCache()
        val paid = server.control.subscription(s.biz)!!.paidUntil!!
        val expected = ZonedDateTime.ofInstant(java.time.Instant.ofEpochMilli(maxOf(now, until)), Tenants.ZONE).plusMonths(1).toInstant().toEpochMilli()
        assertTrue(kotlin.math.abs(paid - expected) < 120_000, "pagado hasta $paid, se esperaba $expected")
        val pay = c.view(s).payments.first()
        assertTrue(pay.auto); assertEquals("aprobado", pay.state)
        val receipt = mails("Recibo: plan").single()
        assertTrue("Cobramos ${Billing.money(amount)} a tu Visa ••4021" in receipt.third, receipt.third)
        // El panel lo ve cobrado.
        val adm = server.autoRenew.admin()
        assertEquals("cobrado", adm.rows.single().state)
        assertEquals(amount, adm.paidMonth)
    }

    @Test
    fun sinRespuestaSeConsultaAntesDeReintentar() = testApplication {
        val c = api()
        val s = c.business()
        val azul = FakeAzul()
        server.pay.azulHttp = azul.handler()
        val until = System.currentTimeMillis() - 3_600_000L
        withCard(s.biz, until)
        // El banco cobró pero la respuesta no llegó: se consulta (VerifyPayment) y se aplica, sin una segunda venta.
        azul.timeout = true
        server.autoRenew.run()
        assertEquals(1, azul.sales.size)
        server.control.forgetCache()
        assertTrue(server.control.subscription(s.biz)!!.paidUntil!! > until + 20 * day)
        assertEquals("aprobado", server.control.paymentsOf(s.biz).first().state)

        // Siguiente vencimiento: ni la venta ni la consulta responden → queda "sin respuesta" y NO se vuelve a cobrar.
        val until2 = System.currentTimeMillis() + 10 * day
        azul.verifyDown = true
        paidUntil(s.biz, until2)
        val due = localNoon(until2, 0)
        server.autoRenew.run(due)
        assertEquals(2, azul.sales.size)
        assertEquals("sin_respuesta", server.control.autoCharges(s.biz, until2).single().state)
        server.autoRenew.run(localNoon(until2, 2)); server.autoRenew.run(localNoon(until2, 4))
        assertEquals(2, azul.sales.size, "mientras no se sepa, no se cobra otra vez")
        assertEquals(until2, server.control.subscription(s.biz)!!.paidUntil)
        // El banco vuelve: dice que esa venta sí se cobró → se aplica una vez.
        azul.verifyDown = false
        assertEquals(1, server.autoRenew.resolveUnsure(localNoon(until2, 4)))
        server.control.forgetCache()
        assertTrue(server.control.subscription(s.biz)!!.paidUntil!! > until2 + 20 * day)
        assertEquals(0, server.autoRenew.resolveUnsure(localNoon(until2, 4)))
        assertEquals(2, azul.sales.size)
        assertEquals("cobrado", server.control.autoCharges(s.biz, until2).single().state)

        // Otro vencimiento: la venta nunca llegó al banco. La consulta dice "no la tengo" → cuenta como fallida (sin cobrar)
        // y el reintento de los 2 días va con una orden nueva.
        val until3 = System.currentTimeMillis() + 40 * day
        paidUntil(s.biz, until3)
        azul.lost = true
        server.autoRenew.run(localNoon(until3, 0))
        assertEquals(3, azul.sales.size)
        assertEquals("fallo", server.control.autoCharges(s.biz, until3).single().state)
        assertEquals(until3, server.control.subscription(s.biz)!!.paidUntil)
        azul.lost = false; azul.timeout = false
        server.autoRenew.run(localNoon(until3, 2))
        assertEquals(4, azul.sales.size)
        assertTrue(azul.sales[2]["OrderNumber"] != azul.sales[3]["OrderNumber"])
        server.control.forgetCache()
        assertTrue(server.control.subscription(s.biz)!!.paidUntil!! > until3 + 20 * day)
    }

    @Test
    fun falloReintentaALos2Y4DiasYSeApaga() = testApplication {
        val c = api()
        val s = c.business()
        val azul = FakeAzul().apply { iso = "51" }
        server.pay.azulHttp = azul.handler()
        // Venció hace 4 días (así el "Reintentar" del panel, que usa la hora de verdad, ya puede cobrar).
        val until = System.currentTimeMillis() - 4 * day
        withCard(s.biz, until)
        server.autoRenew.run(localNoon(until, 0))
        assertEquals(1, azul.sales.size)
        val fail = mails("No pudimos cobrar tu plan").single().third
        assertTrue("fondos insuficientes" in fail, fail)
        assertTrue("Lo intentamos otra vez el ${Billing.dayMonth(localNoon(until, 2))} y el ${Billing.dayMonth(localNoon(until, 4))}" in fail, fail)
        // La app ve la alerta: motivo, cuándo se reintenta y hasta cuándo sigue funcionando.
        val info = c.view(s).autoRenew!!
        assertEquals("Fondos insuficientes", info.failed)
        assertEquals(Billing.dayMonth(localNoon(until, 2)), Billing.dayMonth(info.retryAt!!))
        assertEquals("fallo", server.autoRenew.admin().rows.single().state)
        // Al día siguiente no toca; a los 2 días sí (con otra orden); a los 4, el último.
        server.autoRenew.run(localNoon(until, 1))
        assertEquals(1, azul.sales.size)
        server.autoRenew.run(localNoon(until, 2))
        assertEquals(2, azul.sales.size)
        assertTrue(azul.sales[0]["OrderNumber"] != azul.sales[1]["OrderNumber"])
        server.autoRenew.run(localNoon(until, 3))
        server.autoRenew.run(localNoon(until, 4))
        assertEquals(3, azul.sales.size)
        server.autoRenew.run(localNoon(until, 5))
        assertEquals(3, azul.sales.size)
        val card = server.control.savedCard(s.biz)!!
        assertFalse(card.active)
        assertTrue("No se pudo cobrar 3 veces" in card.reason)
        assertTrue("Apagamos la renovación automática" in mails("No pudimos cobrar tu plan").last().third)
        assertEquals(until, server.control.subscription(s.biz)!!.paidUntil)
        // Vuelve el aviso normal de vencimiento.
        assertTrue(server.billing.sendReminders(localNoon(until, 4)) >= 1)
        // "Reintentar" desde el panel con la tarjeta ya buena.
        azul.iso = "00"
        val r = c.postJson("/admin/v1/cobros/auto/${s.biz}/reintentar", "", adminToken)
        assertEquals(HttpStatusCode.OK, r.status, r.bodyAsText())
        assertTrue("Se cobró" in r.bodyAsText())
        assertEquals(4, azul.sales.size)
        assertTrue(server.control.savedCard(s.biz)!!.active)
    }

    @Test
    fun tarjetaVencidaNoSeIntentaEInterruptorApagado() = testApplication {
        val c = api()
        val s = c.business()
        val azul = FakeAzul()
        server.pay.azulHttp = azul.handler()
        val until = System.currentTimeMillis() + 10 * day
        withCard(s.biz, until, expires = "202401")
        server.autoRenew.run(localNoon(until, -3))
        assertEquals(1, mails("Tu tarjeta guardada está vencida").size)
        assertTrue(mails("se renueva tu plan").isEmpty())
        server.autoRenew.run(localNoon(until, 0))
        assertTrue(azul.sales.isEmpty())
        assertFalse(server.control.savedCard(s.biz)!!.active)
        assertTrue(c.view(s).autoRenew!!.expired)
        assertEquals(HttpStatusCode.Conflict, c.postJson("/v1/cobro/auto", AutoRenewSwitch(true), s.token, s.user).status)

        // Tarjeta buena pero el panel apagó el cobro automático: no se cobra nada y quedan los avisos normales.
        withCard(s.biz, until)
        val off = c.postJson("/admin/v1/cobros/auto", AutoRenewSwitch(false), adminToken)
        assertEquals(HttpStatusCode.OK, off.status, off.bodyAsText())
        server.autoRenew.run(localNoon(until, 0))
        server.autoRenew.run(localNoon(until, 2))
        assertTrue(azul.sales.isEmpty())
        assertTrue(server.billing.sendReminders(localNoon(until, -3)) >= 1)
        assertFalse(c.view(s).autoRenew!!.on)
        assertFalse(c.view(s).autoAvailable)
        server.autoRenew.setOn(true)
        server.autoRenew.run(localNoon(until, 0))
        assertEquals(1, azul.sales.size)
    }

    @Test
    fun sinLasClavesDelApiDeAzulSeMandaElAvisoNormal() = testApplication {
        val c = api()
        val s = c.business()
        val azul = FakeAzul()
        server.pay.azulHttp = azul.handler()
        val until = System.currentTimeMillis() + 10 * day
        withCard(s.biz, until)
        // Sin Auth1/Auth2/certificado: no se intenta cobrar solo y llega el aviso de siempre (con el camino para pagar).
        server.billing.env = mapOf("AZUL_MERCHANT_ID" to "39038540035", "AZUL_AUTH_KEY" to authKey)::get
        assertFalse(c.view(s).autoAvailable)
        server.autoRenew.run(localNoon(until, -3))
        server.autoRenew.run(localNoon(until, 0))
        assertTrue(azul.sales.isEmpty())
        assertTrue(mails("se renueva tu plan").isEmpty())
        assertTrue(server.billing.sendReminders(localNoon(until, -3)) >= 1)
        assertFalse(server.autoRenew.admin().azulApi)
    }

    @Test
    fun quitarTarjetaBorraLaClaveYApagarDesdeLaApp() = testApplication {
        val c = api()
        val s = c.business()
        val azul = FakeAzul()
        server.pay.azulHttp = azul.handler()
        val until = System.currentTimeMillis() + 10 * day
        withCard(s.biz, until)
        val offV: BillingView = c.postJson("/v1/cobro/auto", AutoRenewSwitch(false), s.token, s.user).body()
        assertFalse(offV.autoRenew!!.on)
        server.autoRenew.run(localNoon(until, 0))
        assertTrue(azul.sales.isEmpty())
        c.postJson("/v1/cobro/auto", AutoRenewSwitch(true), s.token, s.user)
        val v: BillingView = c.postJson("/v1/cobro/tarjeta/quitar", "{}", s.token, s.user).body()
        assertNull(v.autoRenew)
        assertNull(server.control.savedCard(s.biz))
        server.background.drain() // borrar en el banco va en la fila de fondo
        assertEquals(listOf("734016F2-00E5-4611-948C-8179FB2B8C74"), azul.deleted)
        db().use { cn ->
            cn.createStatement().executeQuery("SELECT COUNT(*) FROM tarjeta_plan").use { rs -> rs.next(); assertEquals(0, rs.getInt(1)) }
        }
        server.autoRenew.run(localNoon(until, 0))
        assertTrue(azul.sales.isEmpty())
        // Sin sesión de dueño no se puede tocar.
        assertEquals(HttpStatusCode.Unauthorized, c.postJson("/v1/cobro/tarjeta/quitar", "{}").status)
    }

    @Test
    fun cambiarTarjetaSinCobrarConAzul() = testApplication {
        val c = api()
        val s = c.business()
        val azul = FakeAzul()
        server.pay.azulHttp = azul.handler()
        withCard(s.biz, System.currentTimeMillis() + 10 * day)
        val start: PlanPayStart = c.postJson("/v1/cobro/tarjeta", "{}", s.token, s.user).body()
        val page = c.get(path(start.url)).bodyAsText()
        assertTrue("Cambiar tarjeta" in page && "No se cobra nada" in page, page)
        val go = c.submitForm(path(start.url) + "/ir", parameters { append("acepto", "1") }).bodyAsText()
        assertTrue("https://pruebas.azul.com.do/PaymentPage/?Datavault=1" in go, go)
        assertEquals("CREATE", hidden(go, "TrxType"))
        assertNull(hidden(go, "Amount"))
        val t = linkedMapOf("IsoCode" to "00", "ResponseMessage" to "APROBADA", "ErrorDescription" to "", "CardNumber" to "554941...8810",
            "DataVaultToken" to "11111111-2222-3333-4444-555555555555", "DataVaultExpiration" to "202912", "DataVaultBrand" to "MASTERCARD")
        t["AuthHash"] = PayEngine.hmac512(authKey, (t.values.joinToString("") + authKey).toByteArray(Charsets.UTF_16LE))
        val back = c.get(path(start.url) + "/aprobado?" + query(t)).bodyAsText()
        assertTrue("Tarjeta guardada" in back && "No se cobró nada" in back, back)
        val card = server.control.savedCard(s.biz)!!
        assertEquals("Mastercard", card.brand); assertEquals("8810", card.last4)
        assertEquals("11111111-2222-3333-4444-555555555555", server.autoRenew.token(card))
        // La clave anterior se borró en Azul; no hubo ninguna venta.
        server.background.drain() // borrar en el banco va en la fila de fondo
        assertEquals(listOf("734016F2-00E5-4611-948C-8179FB2B8C74"), azul.deleted)
        assertTrue(azul.sales.isEmpty())
    }

    @Test
    fun paypalGuardaAlPagarYCobraConElMismoRequestId() = testApplication {
        val c = api()
        val s = c.business()
        server.control.setSetting("cobro.tarjeta", "0")
        val calls = mutableListOf<Triple<String, String?, Map<String, String>>>()
        var capturedUsd = ""
        var dropFirst = true
        val orders = HashMap<String, String>()
        server.pay.paypalHttp = { method, url, body, h ->
            synchronized(calls) { calls += Triple("$method ${url.substringAfter(".com")}", body, h) }
            when {
                url.endsWith("/v1/oauth2/token") -> 200 to """{"access_token":"T"}"""
                url.endsWith("/v2/checkout/orders") && "vault_id" in body!! -> {
                    val rid = h["PayPal-Request-Id"]!!
                    val value = Regex("\"value\":\"([0-9.]+)\"").find(body)!!.groupValues[1]
                    val first = synchronized(orders) { orders.putIfAbsent(rid, "ORDAUTO" + orders.size) == null }
                    if (first && dropFirst) throw java.net.http.HttpTimeoutException("se cortó")
                    201 to """{"id":"${orders[rid]}","status":"COMPLETED","purchase_units":[{"payments":{"captures":[{"id":"CAPA","status":"COMPLETED","amount":{"currency_code":"USD","value":"$value"}}]}}]}"""
                }
                url.endsWith("/v2/checkout/orders") -> {
                    assertTrue("\"store_in_vault\":\"ON_SUCCESS\"" in body!! && "\"usage_type\":\"MERCHANT\"" in body, body)
                    capturedUsd = Regex("\"value\":\"([0-9.]+)\"").find(body)!!.groupValues[1]
                    201 to """{"id":"ORD1","links":[{"rel":"payer-action","href":"https://www.sandbox.paypal.com/checkoutnow?token=ORD1"}]}"""
                }
                method == "DELETE" -> 204 to ""
                else -> 201 to """{"id":"ORD1","status":"COMPLETED","payment_source":{"paypal":{"email_address":"ana.rosario@gmail.com","attributes":{"vault":{"id":"VAULT123","status":"VAULTED","customer":{"id":"C1"}}}}},
                    "purchase_units":[{"payments":{"captures":[{"id":"CAP9","status":"COMPLETED","amount":{"currency_code":"USD","value":"$capturedUsd"}}]}}]}"""
            }
        }
        val start: PlanPayStart = c.postJson("/v1/cobro/en-linea", PlanPayRequest(1, "paypal"), s.token, s.user).body()
        val page = c.get(path(start.url)).bodyAsText()
        assertTrue("Guardar mi cuenta de PayPal y renovar solo cada mes" in page, page)
        val go = c.submitForm(path(start.url) + "/ir", parameters { append("guardar", "1") })
        assertEquals(HttpStatusCode.Found, go.status)
        assertTrue("¡Pago recibido!" in c.get(path(start.url) + "/vuelta?token=ORD1").bodyAsText())
        val card = server.control.savedCard(s.biz)!!
        assertEquals(Payments.PAYPAL, card.provider); assertEquals("PayPal", card.brand)
        assertEquals("VAULT123", server.autoRenew.token(card))

        // El día que vence: la primera respuesta se corta; se repite con el MISMO PayPal-Request-Id y PayPal da el mismo pedido.
        val until = System.currentTimeMillis() - 3_600_000L
        paidUntil(s.biz, until)
        server.autoRenew.run()
        val vaultCalls = calls.filter { it.second?.contains("vault_id") == true }
        assertEquals(2, vaultCalls.size)
        assertEquals(1, vaultCalls.map { it.third["PayPal-Request-Id"] }.distinct().size)
        assertTrue("\"payment_initiator\":\"MERCHANT\"" in vaultCalls[0].second!!)
        server.control.forgetCache()
        assertTrue(server.control.subscription(s.biz)!!.paidUntil!! > until + 20 * day)
        assertEquals("cobrado", server.control.autoCharges(s.biz, until).single().state)
        assertEquals("ORDAUTO0", server.control.autoCharges(s.biz, until).single().paypalOrder)
        // Quitar: se borra también en PayPal.
        c.postJson("/v1/cobro/tarjeta/quitar", "{}", s.token, s.user)
        server.background.drain() // borrar en el banco va en la fila de fondo
        assertTrue(calls.any { it.first == "DELETE /v3/vault/payment-tokens/VAULT123" })
        dropFirst = false
    }

    @Test
    fun practicaConTarjetasDePrueba() = testApplication {
        val c = api()
        val s = c.business()
        server.control.setSetting("cobro.tarjetaProv", Payments.PRACTICE)
        server.control.setSetting("cobro.practica", "1")
        val start: PlanPayStart = c.postJson("/v1/cobro/en-linea", PlanPayRequest(12, "tarjeta"), s.token, s.user).body()
        val page = c.get(path(start.url)).bodyAsText()
        assertTrue("Guardar la tarjeta y renovar sola cada año" in page, page)
        val prac = c.submitForm(path(start.url) + "/ir", parameters { append("guardar", "1") }).bodyAsText()
        assertTrue("fondos insuficientes al renovar" in prac && "tarjeta vencida" in prac, prac)
        c.submitForm(path(start.url) + "/practica", parameters { append("r", "ok"); append("tarjeta", "9995") })
        val card = server.control.savedCard(s.biz)!!
        assertEquals(Payments.PRACTICE, card.provider); assertEquals("9995", card.last4); assertEquals(12, card.months)
        assertTrue(c.view(s).autoRenew!!.practice)
        // Al renovar, la de prueba ••9995 sale "fondos insuficientes" (y nada se cobra).
        val until = System.currentTimeMillis() + 10 * day
        paidUntil(s.biz, until)
        server.autoRenew.run(localNoon(until, 0))
        assertEquals("fallo", server.control.autoCharges(s.biz, until).single().state)
        assertTrue("fondos insuficientes" in mails("No pudimos cobrar tu plan").single().third)
        assertTrue(server.autoRenew.admin().practice)
        // Con la ••4111, la renovación de práctica "pasa" pero el plan no cambia.
        withCard(s.biz, until + day, provider = Payments.PRACTICE, token = "PRUEBA-X-4111")
        server.autoRenew.run(localNoon(until + day, 0))
        assertEquals("practica", server.control.autoCharges(s.biz, until + day).single().state)
        assertEquals(until + day, server.control.subscription(s.biz)!!.paidUntil)
        // Enviar el enlace de pago desde el panel.
        val link = c.postJson("/admin/v1/cobros/auto/${s.biz}/enlace", "", adminToken)
        assertEquals(HttpStatusCode.OK, link.status, link.bodyAsText())
        assertTrue("/v1/pago-plan/" in mails("Enlace para pagar tu plan").single().third)
        assertNotNull(server.billing.admin().auto)
    }
}
