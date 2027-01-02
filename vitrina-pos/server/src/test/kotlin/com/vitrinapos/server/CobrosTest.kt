package com.vitrinapos.server

import com.vitrinapos.data.BookingKind
import com.vitrinapos.data.BookingStatus
import com.vitrinapos.data.CartLine
import com.vitrinapos.data.Op
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.Payments
import com.vitrinapos.data.Time
import com.vitrinapos.data.VehicleType
import com.vitrinapos.net.DeviceCredentials
import com.vitrinapos.net.Message
import com.vitrinapos.net.OpRequest
import com.vitrinapos.net.ApiResponse
import com.vitrinapos.net.BillingView
import com.vitrinapos.net.PlanPayRequest
import com.vitrinapos.net.PlanPayStart
import com.vitrinapos.net.PayAccountReq
import com.vitrinapos.net.PayLinkMade
import com.vitrinapos.net.PayLinkReq
import com.vitrinapos.net.PayProviderReq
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
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import java.nio.file.Files
import java.sql.DriverManager
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Cobros en línea: depósito de reservas con práctica, Azul (firma) y CardNET (consulta), devoluciones y vencidos. */
class CobrosTest {
    private val baseUrl = System.getenv("TEST_DATABASE_URL")!!
    private lateinit var dbName: String
    private lateinit var dbUrl: String
    private lateinit var server: VitrinaServer
    private val adminToken = "admin-" + Secure.token(16)

    @BeforeTest
    fun setUp() {
        dbName = "vt_" + Secure.digits(10)
        DriverManager.getConnection(baseUrl).use { it.createStatement().execute("CREATE DATABASE $dbName") }
        val url = baseUrl.replace(Regex("/[A-Za-z0-9_]+\\?"), "/$dbName?")
        dbUrl = url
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

    private suspend inline fun <reified T> HttpClient.postJson(path: String, body: T, token: String? = null, user: String? = null, ip: String = "10.0.0.1"): HttpResponse =
        post(path) {
            contentType(ContentType.Application.Json); setBody(body)
            header("X-Forwarded-For", ip)
            token?.let { header("Authorization", "Bearer $it") }
            user?.let { header("X-Usuario", it) }
        }

    private class Session(val biz: Long, val token: String, val user: String)

    private suspend fun HttpClient.business(): Session {
        val c: DeviceCredentials = postJson("/v1/cuentas", SignupRequest("cobros@bladi.com", "Mostrador2026", "Bladimir", "Lavadero Bladi", "CARWASH", "1234", "Caja 1", "Android")).body()
        val t: TokenResponse = postJson("/v1/sesion/ficha", TokenRequest(c.deviceId, c.deviceSecret)).body()
        val admin = server.tenants.repo(c.businessId).db.appUserQueries.selectAll().executeAsList().single()
        val u: UserTokenResponse = postJson("/v1/sesion/usuario", UserLoginRequest(admin.id, "1234"), t.token).body()
        return Session(c.businessId, t.token, u.token)
    }

    private suspend fun HttpClient.op(s: Session, op: Op): HttpResponse = postJson("/v1/operaciones", OpRequest(Secure.token(8), op), s.token, s.user)

    private fun tomorrowAt(h: Int) = Time.addDays(Time.startOfDay(), 1) + h * 3_600_000L

    private val settings = mapOf("bookingOn" to "true", "bookingSlug" to "lavadero-bladi", "bookingDays" to "1,2,3,4,5,6,7", "bookingOpen" to "08:00",
        "bookingClose" to "18:00", "bookingMinHours" to "0", "bookingStep" to "30", "bookingPerPhone" to "5")

    /** Saca el número de orden de la página de práctica. */
    private fun order(html: String) = Regex("/v1/pago/lavadero-bladi/([A-Z0-9]+)/").find(html)!!.groupValues[1]

    @Test
    fun depositoDeReservas() = testApplication {
        val c = api()
        val s = c.business()
        val repo = server.tenants.repo(s.biz)
        repo.seedWashServices()
        val svc = repo.bookableServices(BookingKind.WASH)
        val completo = svc.first { it.name == "Lavado completo" }.id
        val encerado = svc.first { it.name == "Encerado" }.id
        assertEquals(HttpStatusCode.OK, c.op(s, Op.SaveSettings(settings + mapOf("payPractice" to "true", "payDeposit" to "true", "payDepositProvider" to Payments.PRACTICE))).status)

        // Un equipo no puede decir que un cobro se aprobó ni poner cuentas conectadas.
        assertEquals(HttpStatusCode.Forbidden, c.op(s, Op.SetPaymentResult(1, Payments.APPROVED)).status)
        c.op(s, Op.SaveSettings(mapOf("payAccounts" to "AZUL:REAL:9999")))
        assertEquals("", repo.currentSettings().payAccounts)

        val info: PubInfo = c.get("/v1/reservas/lavadero-bladi/datos").body()
        assertEquals(PubDeposit(30, 30_000, 2, "Práctica", true), info.deposit)
        val tok = Reservas(server).token("lavadero-bladi", System.currentTimeMillis() - 10_000)
        fun req(at: Long, phone: String) = PubBookingReq(BookingKind.WASH, at, listOf(completo, encerado), "Ana Rosario", phone, "", VehicleType.YIPETA.name, "", "", "", tok)

        // La reserva guarda su hora mientras paga el 30 % (o el mínimo).
        val r1 = c.postJson("/v1/reservas/lavadero-bladi", req(tomorrowAt(10), "8095550101"))
        assertEquals(HttpStatusCode.OK, r1.status, r1.bodyAsText())
        val b1: PubBooking = r1.body()
        assertEquals(BookingStatus.HOLD, b1.status)
        assertEquals(105_000L, b1.total)
        assertEquals(31_500L, b1.deposit)
        assertEquals(105_000L, b1.rest)
        assertTrue(b1.practice && b1.holdUntil > System.currentTimeMillis())
        assertEquals(listOf("Lavado completo", "Encerado"), b1.lines.map { it.name })
        // La hora queda ocupada para los demás.
        assertEquals(HttpStatusCode.UnprocessableEntity, c.postJson("/v1/reservas/lavadero-bladi", req(tomorrowAt(10), "8095550102"), ip = "10.0.0.2").status)

        // Paga en la página de práctica: primero rechazada (sigue esperando), luego aprobada.
        val link = "/v1/reservas/lavadero-bladi/r/${b1.code}/pagar?k=${b1.secret}"
        val p1 = c.get(link)
        assertTrue("form-action 'self' https://pagos.azul.com.do" in p1.headers["Content-Security-Policy"]!!)
        val o1 = order(p1.bodyAsText())
        val no = c.submitForm("/v1/pago/lavadero-bladi/$o1/practica", parameters { append("r", "no") })
        assertEquals(HttpStatusCode.Found, no.status)
        assertTrue(no.headers["Location"]!!.endsWith("/reservas/lavadero-bladi/r/${b1.code}?k=${b1.secret}&pago=no"))
        val declined: PubBooking = c.get("/v1/reservas/lavadero-bladi/r/${b1.code}?k=${b1.secret}").body()
        assertEquals(BookingStatus.HOLD, declined.status)
        assertTrue("Fondos insuficientes" in declined.payNote)
        val o2 = order(c.get(link).bodyAsText())
        val ok = c.submitForm("/v1/pago/lavadero-bladi/$o2/practica", parameters { append("r", "ok") })
        assertTrue(ok.headers["Location"]!!.endsWith("&pago=ok"))
        val paid: PubBooking = c.get("/v1/reservas/lavadero-bladi/r/${b1.code}?k=${b1.secret}").body()
        assertEquals(BookingStatus.CONFIRMED, paid.status)
        assertEquals(31_500L, paid.paid)
        assertEquals(73_500L, paid.rest)
        assertEquals("Visa ••1111", paid.payCard)
        // Un aviso repetido del banco no cambia nada.
        c.submitForm("/v1/pago/lavadero-bladi/$o1/practica", parameters { append("r", "ok") })
        assertEquals(31_500L, repo.bookingById(repo.bookingByCode(b1.code)!!.id)!!.paid)

        // Al cobrar en el mostrador se descuenta el depósito.
        val dep = repo.db.paymentQueries.unapplied().executeAsList().single()
        val sale = Op.RecordSale(listOf(CartLine(completo, "Lavado completo", "", 1.0, 105_000, 0, false, null, false, service = true)), null, "Ana Rosario", 0, PaymentMethods.CASH, 73_500,
            null, "", null, "", System.currentTimeMillis(), prepaid = listOf(dep.id))
        assertEquals(HttpStatusCode.OK, c.op(s, Op.OpenCash(0, "", "")).status)
        c.op(s, sale).let { assertEquals(HttpStatusCode.OK, it.status, it.bodyAsText()) }
        assertNotNull(repo.db.paymentQueries.byId(dep.id).executeAsOne().saleId)
        // No se puede usar dos veces.
        assertEquals(HttpStatusCode.UnprocessableEntity, c.op(s, sale.copy(createdAt = System.currentTimeMillis() + 1)).status)

        // Cancela a tiempo: el depósito queda por devolver; el negocio lo devuelve.
        val b2: PubBooking = c.postJson("/v1/reservas/lavadero-bladi", req(tomorrowAt(12), "8095550103"), ip = "10.0.0.3").body()
        val o3 = order(c.get("/v1/reservas/lavadero-bladi/r/${b2.code}/pagar?k=${b2.secret}").bodyAsText())
        c.submitForm("/v1/pago/lavadero-bladi/$o3/practica", parameters { append("r", "ok") })
        val gone: PubBooking = c.postJson("/v1/reservas/lavadero-bladi/r/${b2.code}/cancelar?k=${b2.secret}", "").body()
        assertEquals(BookingStatus.CANCELLED, gone.status)
        assertEquals(Payments.TO_REFUND, gone.refund)
        val p3 = repo.db.paymentQueries.byOrder(o3).executeAsOne()
        assertEquals(HttpStatusCode.OK, c.op(s, Op.RefundPayment(p3.id, "Devuelto en el portal")).status)
        assertEquals(Payments.REFUNDED, repo.db.paymentQueries.byId(p3.id).executeAsOne().status)

        // Nadie pagó: a los 20 minutos la hora se suelta.
        val b3: PubBooking = c.postJson("/v1/reservas/lavadero-bladi", req(tomorrowAt(14), "8095550104"), ip = "10.0.0.4").body()
        server.pay.sweep(repo, System.currentTimeMillis() + 21 * 60_000)
        val b3x = repo.bookingByCode(b3.code)!!
        assertEquals(BookingStatus.CANCELLED, b3x.status)
        assertEquals("Sin pago", b3x.cancelledBy)
        assertEquals(Payments.EXPIRED, repo.db.paymentQueries.byBooking(b3x.id).executeAsList().single().status)

        // ---------- Azul: claves cifradas, formulario firmado y respuesta revisada ----------
        val save = c.postJson("/v1/cobros/cuenta", PayAccountReq(Payments.AZUL, "TEST", mapOf("merchantId" to "39038540035", "merchantName" to "Lavadero Bladi", "authKey" to "clave-secreta-azul")), s.token, s.user)
        assertEquals(HttpStatusCode.OK, save.status, save.bodyAsText())
        assertEquals("AZUL:TEST:0035", repo.currentSettings().payAccounts)
        assertTrue("clave-secreta-azul" !in (repo.metaGet("pay.AZUL") ?: ""))
        c.op(s, Op.SaveSettings(mapOf("payDepositProvider" to Payments.AZUL)))
        val b4: PubBooking = c.postJson("/v1/reservas/lavadero-bladi", req(tomorrowAt(15), "8095550105"), ip = "10.0.0.5").body()
        assertEquals("Azul", b4.payBy)
        val page = c.get("/v1/reservas/lavadero-bladi/r/${b4.code}/pagar?k=${b4.secret}").bodyAsText()
        assertTrue("https://pruebas.azul.com.do/PaymentPage/Default.aspx" in page && "/reservas-app/pago.js" in page)
        val o4 = Regex("name=\"OrderNumber\" value=\"([A-Z0-9]+)\"").find(page)!!.groupValues[1]
        val creds = server.pay.creds(repo, Payments.AZUL)!!
        val form = PayEngine.azulForm(creds, o4, 31_500, "http://localhost/v1/pago/lavadero-bladi/$o4/aprobado", "http://localhost/v1/pago/lavadero-bladi/$o4/rechazado", "http://localhost/v1/pago/lavadero-bladi/$o4/cancelado")
        assertTrue("value=\"${form["AuthHash"]}\"" in page)
        fun azulBack(hashOk: Boolean): Map<String, String> {
            val p = linkedMapOf("OrderNumber" to o4, "Amount" to "31500", "AuthorizationCode" to "OK1234", "DateTime" to "20261205101500", "ResponseCode" to "ISO8583",
                "IsoCode" to "00", "ResponseMessage" to "APROBADA", "ErrorDescription" to "", "RRN" to "123456789012")
            val text = p.values.joinToString("") + "clave-secreta-azul"
            p["AuthHash"] = if (hashOk) PayEngine.hmac512("clave-secreta-azul", text.toByteArray(Charsets.UTF_16LE)) else "00ff"
            p["CardNumber"] = "411111******4021"; p["AzulOrderId"] = "44556677"
            return p
        }
        // Una respuesta sin firma válida no se acepta.
        val fake = c.get("/v1/pago/lavadero-bladi/$o4/aprobado?" + azulBack(false).entries.joinToString("&") { "${it.key}=${java.net.URLEncoder.encode(it.value, "UTF-8")}" })
        assertTrue(fake.headers["Location"]!!.endsWith("&pago=no"))
        assertEquals(BookingStatus.HOLD, repo.bookingByCode(b4.code)!!.status)
        // Página vieja: se abre otro intento y llega la respuesta buena.
        val o5 = Regex("name=\"OrderNumber\" value=\"([A-Z0-9]+)\"").find(c.get("/v1/reservas/lavadero-bladi/r/${b4.code}/pagar?k=${b4.secret}").bodyAsText())!!.groupValues[1]
        fun back5() = azulBack(true).toMutableMap().also { m ->
            m["OrderNumber"] = o5
            val text = listOf("OrderNumber", "Amount", "AuthorizationCode", "DateTime", "ResponseCode", "IsoCode", "ResponseMessage", "ErrorDescription", "RRN").joinToString("") { m[it]!! } + "clave-secreta-azul"
            m["AuthHash"] = PayEngine.hmac512("clave-secreta-azul", text.toByteArray(Charsets.UTF_16LE)).uppercase()
        }
        val good = c.get("/v1/pago/lavadero-bladi/$o5/aprobado?" + back5().entries.joinToString("&") { "${it.key}=${java.net.URLEncoder.encode(it.value, "UTF-8")}" })
        assertTrue(good.headers["Location"]!!.endsWith("&pago=ok"))
        val p5 = repo.db.paymentQueries.byOrder(o5).executeAsOne()
        assertEquals(Payments.APPROVED, p5.status)
        assertEquals("Visa ••4021", p5.card)
        assertEquals("44556677", p5.ref)
        assertEquals(BookingStatus.CONFIRMED, repo.bookingByCode(b4.code)!!.status)

        // ---------- CardNET: sesión, su página y la consulta del resultado ----------
        val calls = ArrayList<String>()
        server.pay.http = { method, url, body ->
            calls += "$method $url"
            if (method == "POST") 200 to """{"SESSION":"S123","session-key":"K456"}"""
            else 200 to """{"ResponseCode":"00","AuthorizationCode":"CN9988","RetrievalReferenceNumber":"777","CreditCardNumber":"5424********8810"}"""
        }
        assertEquals(HttpStatusCode.OK, c.postJson("/v1/cobros/cuenta", PayAccountReq(Payments.CARDNET, "TEST",
            mapOf("merchantNumber" to "349000001", "merchantTerminal" to "77777777", "merchantType" to "7542", "merchantName" to "Lavadero Bladi")), s.token, s.user).status)
        val tested: Message = c.postJson("/v1/cobros/cuenta/probar", PayProviderReq(Payments.CARDNET), s.token, s.user).body()
        assertTrue("CardNET respondió bien" in tested.message)
        c.op(s, Op.SaveSettings(mapOf("payDepositProvider" to Payments.CARDNET)))
        val b6: PubBooking = c.postJson("/v1/reservas/lavadero-bladi", req(tomorrowAt(16), "8095550106"), ip = "10.0.0.6").body()
        val cp = c.get("/v1/reservas/lavadero-bladi/r/${b6.code}/pagar?k=${b6.secret}").bodyAsText()
        assertTrue("https://labservicios.cardnet.com.do/authorize" in cp && "value=\"S123\"" in cp)
        val o6 = repo.db.paymentQueries.byBooking(repo.bookingByCode(b6.code)!!.id).executeAsList().last().orderNumber
        val back6 = c.post("/v1/pago/lavadero-bladi/$o6/vuelta")
        assertTrue(back6.headers["Location"]!!.endsWith("&pago=ok"))
        assertTrue("GET https://labservicios.cardnet.com.do/sessions/S123?sk=K456" in calls)
        assertEquals("Mastercard ••8810", repo.db.paymentQueries.byOrder(o6).executeAsOne().card)
        assertEquals("", repo.metaGet("paysk.${repo.db.paymentQueries.byOrder(o6).executeAsOne().id}"))

        // Quitar el proveedor con que se cobran los depósitos los apaga (la página deja de pedirlos).
        c.postJson("/v1/cobros/cuenta/quitar", PayProviderReq(Payments.CARDNET), s.token, s.user)
        assertEquals(false, repo.currentSettings().payDeposit)
        assertEquals("AZUL:TEST:0035", repo.currentSettings().payAccounts)
        val plain: PubInfo = c.get("/v1/reservas/lavadero-bladi/datos").body()
        assertEquals(null, plain.deposit)
    }

    @Test
    fun enlaceDePago() = testApplication {
        val c = api()
        val s = c.business()
        val repo = server.tenants.repo(s.biz)
        // Sin encender los enlaces no se puede crear uno.
        val req = PayLinkReq(Payments.TO_RECEIVABLE, null, null, "Carlos Gómez", "8095550111", "Saldo pendiente", "", 485_000)
        assertEquals(HttpStatusCode.Conflict, c.postJson("/v1/cobros/enlace", req, s.token, s.user).status)
        c.op(s, Op.SaveSettings(mapOf("payPractice" to "true", "payLink" to "true", "payLinkProvider" to Payments.PRACTICE)))
        // Cliente con dos ventas a crédito.
        val cid = c.op(s, Op.SaveClient(null, "Carlos Gómez", "8095550111", "", "", "", "", creditLimit = 10_000_000)).body<ApiResponse>().result.jsonPrimitive.long
        c.op(s, Op.OpenCash(0, "", ""))
        fun credit(price: Long) = Op.RecordSale(listOf(CartLine(null, "Servicio", "", 1.0, price, 0, false, null, false, service = true)), cid, "Carlos Gómez", 0,
            PaymentMethods.CREDIT, 0, null, "", null, "", System.currentTimeMillis(), dueAt = System.currentTimeMillis() + 30 * 86_400_000L)
        assertEquals(HttpStatusCode.OK, c.op(s, credit(235_000)).status)
        assertEquals(HttpStatusCode.OK, c.op(s, credit(250_000)).status)
        // No se cobra más de lo que debe; un equipo no puede crear enlaces por su cuenta.
        assertEquals(HttpStatusCode.UnprocessableEntity, c.postJson("/v1/cobros/enlace", req.copy(clientId = cid, amount = 500_000), s.token, s.user).status)
        assertEquals(HttpStatusCode.Forbidden, c.op(s, Op.CreatePayLink("1-AAAA", Payments.TO_SALE, null, null, "X", "", "", "", 100, 3, Payments.PRACTICE)).status)
        val made: PayLinkMade = c.postJson("/v1/cobros/enlace", req.copy(clientId = cid, detail = "Factura #1|235000\nFactura #2|250000"), s.token, s.user).body()
        assertTrue(made.url.endsWith("/reservas/p/${made.code}"), made.url)
        assertTrue(made.code.startsWith(s.biz.toString(36).uppercase() + "-"))

        // El cliente abre el enlace (queda anotado) y paga en práctica.
        assertEquals(HttpStatusCode.OK, c.get("/reservas/p/${made.code}").status)
        val pub: PubLink = c.get("/v1/enlace/${made.code}").body()
        assertEquals("OPEN", pub.state)
        assertEquals(485_000L, pub.amount)
        assertEquals(listOf("Factura #1", "Factura #2"), pub.lines.map { it.name })
        assertEquals(1L, repo.db.payLinkQueries.byCode(made.code).executeAsOne().opens)
        assertEquals(HttpStatusCode.NotFound, c.get("/v1/enlace/${made.code.dropLast(1)}${if (made.code.last() == 'Z') 'Y' else 'Z'}").status)
        val page = c.get("/v1/enlace/${made.code}/pagar").bodyAsText()
        val order = Regex("/v1/pago/e\\.${made.code}/([A-Z0-9]+)/practica").find(page)!!.groupValues[1]
        val back = c.submitForm("/v1/pago/e.${made.code}/$order/practica", parameters { append("r", "ok") })
        assertTrue(back.headers["Location"]!!.endsWith("/reservas/p/${made.code}?pago=ok"), back.headers["Location"])
        val paid: PubLink = c.get("/v1/enlace/${made.code}").body()
        assertEquals("PAID", paid.state)
        assertEquals(0L, paid.left)
        assertEquals("Visa ••1111", paid.card)
        // El abono quedó anotado solo y la deuda en cero.
        assertEquals(0L, repo.db.saleQueries.balanceOfClient(cid).executeAsOne())
        val pmt = repo.db.paymentQueries.byOrder(order).executeAsOne()
        assertNotNull(pmt.creditNumber)
        assertTrue(repo.db.paymentQueries.unapplied().executeAsList().isEmpty())
        // Pagado, ya no se puede volver a pagar; no se devuelve sin anular el abono.
        assertTrue("ya no está activo" in c.get("/v1/enlace/${made.code}/pagar").bodyAsText())
        assertEquals(HttpStatusCode.UnprocessableEntity, c.op(s, Op.RefundPayment(pmt.id)).status)

        // Venta a distancia: lo pagado queda para descontarlo en la caja; un enlace anulado no se paga.
        val sale: PayLinkMade = c.postJson("/v1/cobros/enlace", PayLinkReq(Payments.TO_SALE, null, null, "María Pérez", "8095550122", "Venta a distancia", "", 145_000), s.token, s.user).body()
        val l2 = repo.db.payLinkQueries.byCode(sale.code).executeAsOne()
        assertEquals(HttpStatusCode.OK, c.op(s, Op.CancelPayLink(l2.id)).status)
        assertEquals("CANCELLED", c.get("/v1/enlace/${sale.code}").body<PubLink>().state)
        val sale2: PayLinkMade = c.postJson("/v1/cobros/enlace", PayLinkReq(Payments.TO_SALE, null, null, "María Pérez", "8095550122", "Venta a distancia", "", 145_000), s.token, s.user).body()
        val o2 = Regex("/v1/pago/e\\.${sale2.code}/([A-Z0-9]+)/practica").find(c.get("/v1/enlace/${sale2.code}/pagar").bodyAsText())!!.groupValues[1]
        c.submitForm("/v1/pago/e.${sale2.code}/$o2/practica", parameters { append("r", "ok") })
        assertEquals(listOf(145_000L), repo.db.paymentQueries.unapplied().executeAsList().map { it.amount })
    }

    @Test
    fun pagoDelPlanEnLinea() = testApplication {
        val c = api()
        val s = c.business()
        // Sin nada encendido, solo queda la transferencia (si hay cuentas).
        val v0: BillingView = c.get("/v1/cobro") { header("Authorization", "Bearer ${s.token}"); header("X-Usuario", s.user) }.body()
        assertTrue("tarjeta" !in v0.methods && "paypal" !in v0.methods)
        // Tu panel: tarjeta con práctica, PayPal con tasa RD$59.35.
        val saved = c.postJson("/admin/v1/cobros/ajustes", BillingSettings(accounts = "Banco Popular · 123", card = true, cardProvider = Payments.PRACTICE,
            paypalOn = true, rate = 5935, practice = true), adminToken)
        assertEquals(HttpStatusCode.OK, saved.status, saved.bodyAsText())
        suspend fun view(): BillingView = c.get("/v1/cobro") { header("Authorization", "Bearer ${s.token}"); header("X-Usuario", s.user) }.body()
        val v = view()
        assertEquals(listOf("tarjeta", "paypal", "transferencia"), v.methods)
        assertEquals(5935L, v.rate)
        val one = v.options.first { it.months == 1 }
        assertEquals(Math.round(one.amount * 100.0 / 5935), one.usd)

        // Tarjeta (práctica): va a la página y aprueba, pero la práctica no cobra: el plan NO se extiende (queda anotada como práctica).
        val before = server.control.subscription(s.biz)!!
        val start: PlanPayStart = c.postJson("/v1/cobro/en-linea", PlanPayRequest(1, "tarjeta"), s.token, s.user).body()
        val path = start.url.substringAfter("://").substringAfter('/').let { "/$it" }
        // Primero "Pagar tu plan" con la casilla de guardar la tarjeta (Cobros 2); sin marcarla, se sigue a la práctica.
        assertTrue("Guardar la tarjeta y renovar sola" in c.get(path).bodyAsText())
        assertTrue("Simular pago aprobado" in c.submitForm("$path/ir", parameters { }).bodyAsText())
        val done = c.submitForm("$path/practica", parameters { append("r", "ok") }).bodyAsText()
        assertTrue("Pago de práctica aprobado" in done && "no se cobró nada" in done, done)
        val after = view()
        assertEquals(v.state, after.state)
        assertEquals(before.paidUntil, server.control.subscription(s.biz)!!.paidUntil)
        assertEquals("practica", server.control.payment(start.paymentId)!!.state)
        assertTrue(after.payments.none { it.state == "aprobado" })
        // Volver a la misma página tampoco extiende nada; ni el panel puede aprobar una práctica.
        c.submitForm("$path/practica", parameters { append("r", "ok") })
        assertEquals(HttpStatusCode.Conflict, c.postJson("/admin/v1/cobros/${start.paymentId}/aprobar", "", adminToken).status)
        assertEquals(before.paidUntil, server.control.subscription(s.biz)!!.paidUntil)
        assertEquals("practica", server.billing.admin().online.single { it.id == start.paymentId }.state)
        // Una dirección inventada no existe.
        assertEquals(HttpStatusCode.NotFound, c.get("/v1/pago-plan/${start.paymentId}.malo").status)

        // PayPal de verdad (simulado): el pedido va en dólares y solo vale si PayPal cobró el monto exacto.
        server.billing.env = mapOf("PAYPAL_CLIENT_ID" to "id", "PAYPAL_SECRET" to "secreto")::get
        val calls = ArrayList<String>()
        var captured = "31.85"
        server.pay.paypalHttp = { method, url, body, _ ->
            calls += "$method ${url.substringAfter(".com")}"
            when {
                url.endsWith("/v1/oauth2/token") -> 200 to """{"access_token":"T"}"""
                url.endsWith("/v2/checkout/orders") -> { assertTrue("\"currency_code\":\"USD\"" in body!!); 201 to """{"id":"ORD1","links":[{"rel":"payer-action","href":"https://www.sandbox.paypal.com/checkoutnow?token=ORD1"}]}""" }
                else -> 201 to """{"id":"ORD1","status":"COMPLETED","purchase_units":[{"payments":{"captures":[{"id":"CAP9","status":"COMPLETED","amount":{"currency_code":"USD","value":"$captured"}}]}}]}"""
            }
        }
        c.postJson("/admin/v1/cobros/ajustes", BillingSettings(card = true, cardProvider = Payments.PRACTICE, paypalOn = true, rate = 5935, practice = false), adminToken)
        val usd = view().options.first { it.months == 1 }.usd
        captured = String.format(java.util.Locale.US, "%d.%02d", usd / 100, usd % 100)
        val pp: PlanPayStart = c.postJson("/v1/cobro/en-linea", PlanPayRequest(1, "paypal"), s.token, s.user).body()
        val ppPath = pp.url.substringAfter("://").substringAfter('/').let { "/$it" }
        assertTrue("Guardar mi cuenta de PayPal" in c.get(ppPath).bodyAsText())
        val go = c.submitForm("$ppPath/ir", parameters { })
        assertEquals(HttpStatusCode.Found, go.status)
        assertTrue(go.headers["Location"]!!.startsWith("https://www.sandbox.paypal.com/checkoutnow"))
        c.get("$ppPath/vuelta?token=ORD1&PayerID=X").bodyAsText().let { assertTrue("¡Pago recibido!" in it, it) }
        val ppPaid = view().payments.first()
        assertEquals(usd, ppPaid.usd)
        assertEquals("paypal", ppPaid.method)
        assertTrue(calls.any { it.startsWith("POST /v2/checkout/orders/ORD1/capture") })

        // Si PayPal cobró otro monto, no se da por pagado.
        captured = "1.00"
        val bad: PlanPayStart = c.postJson("/v1/cobro/en-linea", PlanPayRequest(1, "paypal"), s.token, s.user).body()
        val badPath = bad.url.substringAfter("://").substringAfter('/').let { "/$it" }
        c.submitForm("$badPath/ir", parameters { })
        assertTrue("no pasó" in c.get("$badPath/vuelta?token=ORD1").bodyAsText())
        assertEquals(1, view().payments.count { it.state == "aprobado" })
    }

    @Test
    fun paypalDeLosNegocios() = testApplication {
        val c = api()
        val s = c.business()
        val repo = server.tenants.repo(s.biz)
        repo.seedWashServices()
        val completo = repo.bookableServices(BookingKind.WASH).first { it.name == "Lavado completo" }.id
        var captured = ""
        server.pay.paypalHttp = { _, url, body, _ ->
            when {
                url.endsWith("/v1/oauth2/token") -> 200 to """{"access_token":"T"}"""
                url.endsWith("/v2/checkout/orders") -> {
                    val order = Regex("\"reference_id\":\"([A-Z0-9]+)\"").find(body!!)!!.groupValues[1]
                    201 to """{"id":"PP-$order","links":[{"rel":"payer-action","href":"https://www.sandbox.paypal.com/checkoutnow?token=PP-$order"}]}"""
                }
                else -> 201 to """{"id":"X","status":"COMPLETED","payment_source":{"paypal":{"email_address":"ana.rosario@gmail.com"}},
                    "purchase_units":[{"payments":{"captures":[{"id":"CAP1","status":"COMPLETED","amount":{"currency_code":"USD","value":"$captured"}}]}}]}"""
            }
        }
        // El negocio conecta su PayPal y pone su tasa; los depósitos solo con PayPal (sin tarjeta).
        val con = c.postJson("/v1/cobros/cuenta", PayAccountReq(Payments.PAYPAL, "TEST", mapOf("clientId" to "AXk3CLIENTE", "secret" to "secreto")), s.token, s.user)
        assertEquals(HttpStatusCode.OK, con.status, con.bodyAsText())
        assertTrue("PayPal respondió bien" in c.postJson("/v1/cobros/cuenta/probar", PayProviderReq(Payments.PAYPAL), s.token, s.user).body<Message>().message)
        c.op(s, Op.SaveSettings(settings + mapOf("payDeposit" to "true", "payDepositProvider" to Payments.AZUL, "payDepositPaypal" to "true", "payPaypalRate" to "5935",
            "payLink" to "true", "payLinkPaypal" to "true")))
        assertEquals("PAYPAL:TEST:ENTE", repo.currentSettings().payAccounts)
        val info: PubInfo = c.get("/v1/reservas/lavadero-bladi/datos").body()
        assertTrue(info.deposit!!.paypal)
        val tok = Reservas(server).token("lavadero-bladi", System.currentTimeMillis() - 10_000)
        val b: PubBooking = c.postJson("/v1/reservas/lavadero-bladi", PubBookingReq(BookingKind.WASH, tomorrowAt(10), listOf(completo), "Ana Rosario", "8095550101", "",
            VehicleType.YIPETA.name, "", "", "", tok)).body()
        assertEquals(BookingStatus.HOLD, b.status)
        assertEquals(false, b.cardOffered)
        assertEquals(Payments.usd(b.deposit, 5935), b.paypalUsd)
        captured = String.format(java.util.Locale.US, "%d.%02d", b.paypalUsd / 100, b.paypalUsd % 100)
        // Con tarjeta no se puede (no hay); con PayPal va a PayPal y vuelve pagado.
        assertTrue("con tarjeta" in c.get("/v1/reservas/lavadero-bladi/r/${b.code}/pagar?k=${b.secret}").bodyAsText())
        val go = c.get("/v1/reservas/lavadero-bladi/r/${b.code}/pagar?k=${b.secret}&m=paypal")
        assertEquals(HttpStatusCode.Found, go.status)
        val orderId = go.headers["Location"]!!.substringAfter("token=")
        val p = repo.db.paymentQueries.byBooking(repo.bookingByCode(b.code)!!.id).executeAsList().last()
        assertEquals(Payments.PAYPAL, p.provider)
        val back = c.get("/v1/pago/lavadero-bladi/${p.orderNumber}/vuelta?token=$orderId&PayerID=Z")
        assertTrue(back.headers["Location"]!!.endsWith("&pago=ok"), back.headers["Location"])
        val paid: PubBooking = c.get("/v1/reservas/lavadero-bladi/r/${b.code}?k=${b.secret}").body()
        assertEquals(BookingStatus.CONFIRMED, paid.status)
        assertEquals(b.paypalUsd, paid.paidUsd)
        assertEquals("an••@gmail.com", paid.payCard)

        // Enlace de pago con PayPal: el cliente elige PayPal y se cobra en dólares.
        val made: PayLinkMade = c.postJson("/v1/cobros/enlace", PayLinkReq(Payments.TO_SALE, null, null, "Carlos Gómez", "8095550111", "Venta a distancia", "", 485_000), s.token, s.user).body()
        val pub: PubLink = c.get("/v1/enlace/${made.code}").body()
        assertEquals(Payments.usd(485_000, 5935), pub.paypalUsd)
        assertEquals(false, pub.cardOffered)
        captured = String.format(java.util.Locale.US, "%d.%02d", pub.paypalUsd / 100, pub.paypalUsd % 100)
        val lgo = c.get("/v1/enlace/${made.code}/pagar?m=paypal")
        assertEquals(HttpStatusCode.Found, lgo.status)
        val lp = repo.db.paymentQueries.byLink(repo.db.payLinkQueries.byCode(made.code).executeAsOne().id).executeAsList().last()
        assertTrue(c.get("/v1/pago/e.${made.code}/${lp.orderNumber}/vuelta?token=${lgo.headers["Location"]!!.substringAfter("token=")}").headers["Location"]!!.endsWith("?pago=ok"))
        val lpaid: PubLink = c.get("/v1/enlace/${made.code}").body()
        assertEquals("PAID", lpaid.state)
        assertEquals(pub.paypalUsd, lpaid.paidUsd)

        // Quitar PayPal apaga "También PayPal".
        c.postJson("/v1/cobros/cuenta/quitar", PayProviderReq(Payments.PAYPAL), s.token, s.user)
        assertEquals(false, repo.currentSettings().payDepositPaypal)
    }

    /** CardNET simulado: cada sesión nueva es S1, S2…; la consulta de cada una responde lo que diga [cardnet] (nada = todavía sin resultado). */
    private val cardnet = HashMap<String, Pair<Int, String>>()
    private fun fakeCardnet() {
        var n = 0
        server.pay.http = { method, url, _ ->
            if (method == "POST") { n++; 200 to """{"SESSION":"S$n","session-key":"K$n"}""" }
            else cardnet[url.substringAfter("/sessions/").substringBefore('?')] ?: (200 to "{}")
        }
    }
    private val cardnetOk = 200 to """{"ResponseCode":"00","AuthorizationCode":"CN9988","RetrievalReferenceNumber":"777","CreditCardNumber":"5424********8810"}"""

    @Test
    fun intentoViejoAprobadoTarde() = testApplication {
        val c = api()
        val s = c.business()
        val repo = server.tenants.repo(s.biz)
        repo.seedWashServices()
        val completo = repo.bookableServices(BookingKind.WASH).first { it.name == "Lavado completo" }.id
        fakeCardnet()
        assertEquals(HttpStatusCode.OK, c.postJson("/v1/cobros/cuenta", PayAccountReq(Payments.CARDNET, "TEST",
            mapOf("merchantNumber" to "349000001", "merchantTerminal" to "77777777", "merchantType" to "7542", "merchantName" to "Lavadero Bladi")), s.token, s.user).status)
        c.op(s, Op.SaveSettings(settings + mapOf("payDeposit" to "true", "payDepositProvider" to Payments.CARDNET)))
        val tok = Reservas(server).token("lavadero-bladi", System.currentTimeMillis() - 10_000)
        suspend fun book(h: Int, phone: String, ip: String): PubBooking = c.postJson("/v1/reservas/lavadero-bladi",
            PubBookingReq(BookingKind.WASH, tomorrowAt(h), listOf(completo), "Ana Rosario", phone, "", VehicleType.YIPETA.name, "", "", "", tok), ip = ip).body()
        val b = book(10, "8095550101", "10.0.1.1")
        val bid = repo.bookingByCode(b.code)!!.id
        fun tries() = repo.db.paymentQueries.byBooking(bid).executeAsList()

        // Primer intento (S1); el cliente vuelve a intentar (S2): los anteriores NO se dan por rechazados, siguen abiertos.
        c.get("/v1/reservas/lavadero-bladi/r/${b.code}/pagar?k=${b.secret}")
        c.get("/v1/reservas/lavadero-bladi/r/${b.code}/pagar?k=${b.secret}")
        val (a1, a2) = tries().takeLast(2)
        assertTrue(tries().all { it.status == Payments.PENDING })
        // Volver por "cancelar" sin que el banco diga nada no rechaza el cobro.
        assertTrue(c.post("/v1/pago/lavadero-bladi/${a2.orderNumber}/cancelado").headers["Location"]!!.endsWith("&pago=no"))
        assertEquals(Payments.PENDING, repo.db.paymentQueries.byId(a2.id).executeAsOne().status)
        assertEquals(BookingStatus.HOLD, repo.bookingById(bid)!!.status)

        // El banco aprueba el primer intento más tarde: se anota y la reserva queda pagada.
        cardnet["S1"] = cardnetOk
        assertTrue(c.post("/v1/pago/lavadero-bladi/${a1.orderNumber}/vuelta").headers["Location"]!!.endsWith("&pago=ok"))
        assertEquals(Payments.APPROVED, repo.db.paymentQueries.byId(a1.id).executeAsOne().status)
        assertEquals(b.deposit, repo.bookingById(bid)!!.paid)
        assertTrue(repo.bookingById(bid)!!.status in setOf(BookingStatus.CONFIRMED, BookingStatus.NEW))

        // El segundo también se cobró (dos pestañas) y el cliente cerró la página: el barrido le pregunta al banco antes de
        // vencerlo; los dos pagos quedan anotados y el repetido, por devolver (no se pierde dinero ni se cuenta dos veces).
        cardnet["S2"] = cardnetOk
        server.pay.sweep(repo, System.currentTimeMillis() + 21 * 60_000)
        val second = repo.db.paymentQueries.byId(a2.id).executeAsOne()
        assertEquals(Payments.TO_REFUND, second.status)
        assertEquals("Mastercard ••8810", second.card)
        assertEquals(b.deposit, repo.bookingById(bid)!!.paid)

        // Un rechazo comprobado no impide anotar una aprobación comprobada que llegue después.
        val b2 = book(12, "8095550102", "10.0.1.2")
        val bid2 = repo.bookingByCode(b2.code)!!.id
        c.get("/v1/reservas/lavadero-bladi/r/${b2.code}/pagar?k=${b2.secret}")
        val p3 = repo.db.paymentQueries.byBooking(bid2).executeAsList().last()
        cardnet["S3"] = 200 to """{"ResponseCode":"51","ResponseMessage":"FONDOS","CreditCardNumber":"5424********8810"}"""
        assertTrue(c.post("/v1/pago/lavadero-bladi/${p3.orderNumber}/vuelta").headers["Location"]!!.endsWith("&pago=no"))
        assertEquals(Payments.DECLINED, repo.db.paymentQueries.byId(p3.id).executeAsOne().status)
        server.pay.record(repo, p3, PayOutcome(Payments.APPROVED, "CN1", "Mastercard ••8810", "778"))
        assertEquals(Payments.APPROVED, repo.db.paymentQueries.byId(p3.id).executeAsOne().status)
        assertEquals(b2.deposit, repo.bookingById(bid2)!!.paid)

        // Nadie pagó: el banco lo confirma y la hora se suelta; si el banco no responde, se espera antes de soltarla.
        val b3 = book(14, "8095550103", "10.0.1.3")
        val bid3 = repo.bookingByCode(b3.code)!!.id
        c.get("/v1/reservas/lavadero-bladi/r/${b3.code}/pagar?k=${b3.secret}")
        val p4 = repo.db.paymentQueries.byBooking(bid3).executeAsList().last()
        cardnet["S4"] = 503 to "caído"
        server.pay.sweep(repo, System.currentTimeMillis() + 22 * 60_000)
        assertEquals(Payments.PENDING, repo.db.paymentQueries.byId(p4.id).executeAsOne().status)
        assertEquals(BookingStatus.HOLD, repo.bookingById(bid3)!!.status)
        cardnet["S4"] = 200 to """{"ResponseCode":"51","ResponseMessage":"FONDOS"}"""
        server.pay.sweep(repo, System.currentTimeMillis() + 30 * 60_000)
        assertEquals(Payments.EXPIRED, repo.db.paymentQueries.byId(p4.id).executeAsOne().status)
        assertEquals(BookingStatus.CANCELLED, repo.bookingById(bid3)!!.status)
    }

    @Test
    fun revisionDePagosDelPlan() = testApplication {
        val c = api()
        val s = c.business()
        fakeCardnet()
        server.billing.env = mapOf("CARDNET_MERCHANT_NUMBER" to "349000001", "CARDNET_TERMINAL" to "77777777",
            "PAYPAL_CLIENT_ID" to "id", "PAYPAL_SECRET" to "secreto")::get
        assertEquals(HttpStatusCode.OK, c.postJson("/admin/v1/cobros/ajustes", BillingSettings(card = true, cardProvider = Payments.CARDNET, paypalOn = true, rate = 5935), adminToken).status)
        suspend fun start(method: String): Pair<Long, String> {
            val st: PlanPayStart = c.postJson("/v1/cobro/en-linea", PlanPayRequest(1, method), s.token, s.user).body()
            val path = st.url.substringAfter("://").substringAfter('/').let { "/$it" }
            // PayPal pasa antes por "Pagar tu plan" (casilla de guardar la cuenta); CardNET no guarda tarjetas y va directo.
            if ("/ir\"" in c.get(path).bodyAsText()) c.submitForm("$path/ir", parameters { })
            return st.paymentId to path
        }
        fun paidUntil() = server.control.subscription(s.biz)!!.paidUntil

        // Pagó con tarjeta y cerró la pestaña: nadie volvió. La revisión de fondo le pregunta a CardNET y extiende el plan una sola vez.
        val (id1, path1) = start("tarjeta")
        assertEquals(0, server.billing.reconcile())
        assertEquals("en_linea", server.control.payment(id1)!!.state)
        assertEquals("en_linea", server.billing.admin().online.single { it.id == id1 }.state)
        cardnet["S1"] = cardnetOk
        assertEquals(1, server.billing.reconcile())
        val p1 = server.control.payment(id1)!!
        assertEquals("aprobado", p1.state)
        assertEquals(p1.until, paidUntil())
        assertEquals(0, server.billing.reconcile())
        assertTrue("¡Pago recibido!" in c.get("$path1/vuelta").bodyAsText())
        assertEquals(p1.until, paidUntil())
        assertEquals(1, server.control.paymentsOf(s.biz).count { it.state == "aprobado" })

        // La consulta a CardNET falla al volver: no se da por cancelado; la revisión lo aprueba cuando CardNET responde.
        val (id2, path2) = start("tarjeta")
        cardnet["S2"] = 500 to "error"
        assertTrue("No pudimos confirmar" in c.get("$path2/vuelta").bodyAsText())
        assertEquals("en_linea", server.control.payment(id2)!!.state)
        cardnet["S2"] = cardnetOk
        val verified = c.postJson("/admin/v1/cobros/$id2/verificar", "", adminToken)
        assertEquals(HttpStatusCode.OK, verified.status, verified.bodyAsText())
        assertEquals("aprobado", server.control.payment(id2)!!.state)
        assertTrue(paidUntil()!! > p1.until!!)
        val until2 = paidUntil()

        // PayPal: el cobro se cortó (sin respuesta) y la consulta también: queda abierto; después PayPal dice que sí se cobró.
        var paypalUp = false
        server.pay.paypalHttp = { method, url, _, _ ->
            when {
                url.endsWith("/v1/oauth2/token") -> 200 to """{"access_token":"T"}"""
                url.endsWith("/v2/checkout/orders") -> 201 to """{"id":"ORD7","links":[{"rel":"payer-action","href":"https://www.sandbox.paypal.com/checkoutnow?token=ORD7"}]}"""
                !paypalUp -> throw java.net.http.HttpTimeoutException("tiempo")
                method == "GET" -> {
                    val usd = server.control.payment(server.control.onlineRecent(0).first { it.method == "paypal" }.id)!!.usd
                    200 to """{"id":"ORD7","status":"COMPLETED","purchase_units":[{"payments":{"captures":[{"id":"CAP7","status":"COMPLETED","amount":{"currency_code":"USD","value":"${server.pay.usdValue(usd)}"}}]}}]}"""
                }
                else -> 500 to "{}"
            }
        }
        val (id3, path3) = start("paypal")
        assertTrue("No pudimos confirmar" in c.get("$path3/vuelta?token=ORD7").bodyAsText())
        assertEquals("en_linea", server.control.payment(id3)!!.state)
        paypalUp = true
        assertEquals(1, server.billing.reconcile())
        assertEquals("aprobado", server.control.payment(id3)!!.state)
        assertTrue(paidUntil()!! > until2!!)
        assertEquals(0, server.billing.reconcile())
    }

    @Test
    fun aprobacionYPlanJuntos() = testApplication {
        val c = api()
        val s = c.business()
        val id = server.control.addPayment(s.biz, "pro", 1, 189_000, "transferencia", "458812", "")
        val before = server.control.subscription(s.biz)!!.paidUntil
        // Se corta al extender el plan: el pago tampoco queda aprobado (todo o nada).
        DriverManager.getConnection(dbUrl).use {
            it.createStatement().execute("CREATE FUNCTION corte() RETURNS trigger AS \$\$ BEGIN RAISE EXCEPTION 'corte'; END \$\$ LANGUAGE plpgsql")
            it.createStatement().execute("CREATE TRIGGER corte BEFORE UPDATE ON suscripcion FOR EACH ROW EXECUTE FUNCTION corte()")
        }
        assertTrue(runCatching { server.billing.approve(id) }.isFailure)
        assertEquals("pendiente", server.control.payment(id)!!.state)
        assertEquals(before, server.control.subscription(s.biz)!!.paidUntil)
        DriverManager.getConnection(dbUrl).use { it.createStatement().execute("DROP TRIGGER corte ON suscripcion") }
        // Al reintentar se aprueba y extiende una sola vez.
        val p = server.billing.approve(id)
        assertEquals("aprobado", p.state)
        assertEquals(p.until, server.control.subscription(s.biz)!!.paidUntil)
        server.billing.approve(id)
        assertEquals(p.until, server.control.subscription(s.biz)!!.paidUntil)
    }
}
