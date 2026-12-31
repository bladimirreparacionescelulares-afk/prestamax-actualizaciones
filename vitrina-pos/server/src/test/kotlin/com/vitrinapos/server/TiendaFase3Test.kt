package com.vitrinapos.server

import com.vitrinapos.data.Delivery
import com.vitrinapos.data.DeliveryOrigin
import com.vitrinapos.data.DeliveryPay
import com.vitrinapos.data.DeliveryStatus
import com.vitrinapos.data.DeliveryZone
import com.vitrinapos.data.Loyalty
import com.vitrinapos.data.Op
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.Payments
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.Shop
import com.vitrinapos.data.ShopConfig
import com.vitrinapos.data.ShopItemReq
import com.vitrinapos.data.ShopPay
import com.vitrinapos.data.shopLinkOf
import com.vitrinapos.data.shopOrderByCode
import com.vitrinapos.data.shopPointsAvailable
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
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Vitrina Pedidos, fase 3: el directorio (solo los que lo encienden, categorías, abierto ahora, "Te llevan a <sector>" y
 * buscar productos, con límite), "Tarjeta ahora" con la práctica de la pasarela (rechazado, otro intento, aprobado, vencido
 * y lo que se pesa), los puntos (apartar, gastar al cobrar, soltar al rechazar) y el fiao de la cuenta vinculada.
 */
class TiendaFase3Test {
    private val baseUrl = System.getenv("TEST_DATABASE_URL")!!
    private lateinit var dbName: String
    private lateinit var server: VitrinaServer
    private val mail = LogMailer()

    @BeforeTest
    fun setUp() {
        dbName = "vt3_" + Secure.digits(10)
        DriverManager.getConnection(baseUrl).use { it.createStatement().execute("CREATE DATABASE $dbName") }
        val url = baseUrl.replace(Regex("/[A-Za-z0-9_]+\\?"), "/$dbName?")
        val cfg = Config(url, Files.createTempDirectory("negocios").toFile(), Secure.bytes(32), Secure.bytes(32), "admin-" + Secure.token(16))
        server = VitrinaServer(cfg, ControlStore(url), Tenants(cfg.dataDir, cfg.masterKey), mail)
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

    private suspend fun HttpClient.getAs(path: String, token: String? = null, ip: String = "10.0.0.1"): HttpResponse = get(path) {
        header("X-Forwarded-For", ip); token?.let { header("Authorization", "Bearer $it") }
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
    private fun id(r: HttpResponse) = kotlinx.coroutines.runBlocking { r.body<ApiResponse>().result.jsonPrimitive.long }
    private fun p(n: String, price: Long, stock: Double, unit: String = "und") = ProductDraft(null, n, "", null, null, price / 2, price, stock, 0.0, unit, false, true, null, "")

    private val allDay = List(7) { "00:00-24:00" }
    private fun zones(vararg z: Pair<String, Long>) = Delivery.encodeZones(z.map { DeliveryZone(it.first, it.second) })

    private fun order(items: List<ShopItemReq>, phone: String, token: String, pay: String = Shop.PAY_CASH, usePoints: Boolean = false) =
        PubShopOrderReq(items, "Los Mina", "María Pérez", phone, "Calle 5 #12, Los Mina", "Casa verde", pay = pay, token = token, usePoints = usePoints)

    @Test
    fun directorioFiltrosSectorYProductos() = testApplication {
        val c = api()
        val sup = c.business("super@esquina.com", "Súper La Esquina", "SUPER")
        val col = c.business("colmado@donjose.com", "Colmado Don José", "COLMADO")
        val fer = c.business("ferre@clavo.com", "Ferretería El Clavo", "HARDWARE")
        c.op(sup, Op.SaveProduct(p("Arroz Selecto 10 lb", 59_000, 50.0), "Dueño"))
        c.op(col, Op.SaveProduct(p("Arroz Campo 5 lb", 29_000, 20.0), "Dueño"))
        c.op(fer, Op.SaveProduct(p("Clavos de 2 pulgadas", 5_000, 200.0), "Dueño"))
        val today = com.vitrinapos.data.Time.local(System.currentTimeMillis()).date.dayOfWeek.ordinal
        // El súper y la ferretería en el directorio; el colmado solo con su enlace. La ferretería cerrada hoy.
        assertEquals(HttpStatusCode.OK, c.op(sup, Op.SaveSettings(mapOf("bookingSlug" to "super-la-esquina", "modDelivery" to "true", "deliveryZones" to zones("Los Mina" to 10_000, "Villa Duarte" to 15_000),
            "shopConfig" to Shop.encode(ShopConfig(on = true, directory = true, hours = allDay, sector = "Los Mina", blurb = "Carnes y víveres", mapLink = "https://maps.google.com/?q=18.4861,-69.8572",
                featuredTitle = "  Envío gratis ", featuredText = "En pedidos desde RD$1,000")),
            "loyalty" to Loyalty.encode(Loyalty.Config(on = true))))).status)
        assertEquals(HttpStatusCode.OK, c.op(col, Op.SaveSettings(mapOf("bookingSlug" to "colmado-don-jose", "modDelivery" to "true", "deliveryZones" to zones("Los Mina" to 5_000),
            "shopConfig" to Shop.encode(ShopConfig(on = true, directory = false, hours = allDay))))).status)
        assertEquals(HttpStatusCode.OK, c.op(fer, Op.SaveSettings(mapOf("bookingSlug" to "ferreteria-el-clavo", "modDelivery" to "true", "deliveryZones" to zones("Alma Rosa" to 20_000),
            "shopConfig" to Shop.encode(ShopConfig(on = true, directory = true, hours = allDay.mapIndexed { i, h -> if (i == today) "" else h }, sector = "Alma Rosa", bakery = true, featuredTitle = "Clavos 2x1"))))).status)
        // Sin sector del cliente: los dos del directorio (el abierto primero); nunca el colmado.
        val all: PubDirectory = c.getAs("/v1/tienda-directorio").body()
        assertEquals(listOf("Súper La Esquina", "Ferretería El Clavo"), all.businesses.map { it.name })
        val su = all.businesses.first()
        assertTrue(su.open); assertTrue(su.points); assertEquals("Supermercado", su.kind); assertEquals(10_000, su.fee); assertEquals("Carnes y víveres", su.blurb)
        assertFalse(all.businesses[1].open); assertTrue(all.businesses[1].openText.startsWith("Cerrado"))
        assertEquals(5, all.categories.size)
        // La oferta destacada: en su tarjeta y en el cartel de Inicio (solo la de los abiertos: la ferretería está cerrada hoy).
        assertEquals("Envío gratis", su.featuredTitle); assertEquals("En pedidos desde RD$1,000", su.featuredText)
        assertEquals(listOf(PubDirOffer("super-la-esquina", "Súper La Esquina", "Envío gratis", "En pedidos desde RD$1,000", "🛒", "SUPER")), all.offers)
        val info: PubShop = c.getAs("/v1/tienda/super-la-esquina/datos").body()
        assertEquals("Envío gratis", info.featuredTitle); assertEquals("SUPER", info.category)
        // Abierto ahora, categorías (la ferretería marcó "También Panaderías") y "Te llevan a <sector>" (sin acentos ni mayúsculas).
        assertEquals(listOf("super-la-esquina"), c.getAs("/v1/tienda-directorio?abierto=1").body<PubDirectory>().businesses.map { it.slug })
        assertEquals(listOf("ferreteria-el-clavo"), c.getAs("/v1/tienda-directorio?cat=BAKERY").body<PubDirectory>().businesses.map { it.slug })
        assertEquals(listOf("super-la-esquina"), c.getAs("/v1/tienda-directorio?cat=SUPER").body<PubDirectory>().businesses.map { it.slug })
        val vd: PubDirectory = c.getAs("/v1/tienda-directorio?sector=villa%20duarte&lat=18.4861&lng=-69.8472").body()
        assertEquals("Te llevan a villa duarte", vd.title)
        assertEquals(listOf("Súper La Esquina"), vd.businesses.map { it.name })
        assertEquals(15_000, vd.businesses.single().fee); assertEquals("Villa Duarte", vd.businesses.single().zone); assertEquals("a 1.1 km", vd.businesses.single().distance)
        assertTrue(c.getAs("/v1/tienda-directorio?sector=Naco").body<PubDirectory>().businesses.isEmpty())
        // Buscar: por nombre del negocio y por producto (solo los del directorio: el arroz del colmado no sale).
        assertEquals(listOf("ferreteria-el-clavo"), c.getAs("/v1/tienda-directorio?q=clavo").body<PubDirectory>().businesses.map { it.slug })
        val arroz: PubDirectory = c.getAs("/v1/tienda-directorio?q=ARROZ").body()
        assertEquals(listOf("Arroz Selecto 10 lb"), arroz.products.map { it.name })
        assertEquals(listOf("super-la-esquina"), arroz.businesses.map { it.slug })
        // Apagar el directorio lo quita al momento.
        c.op(fer, Op.SaveSettings(mapOf("shopConfig" to Shop.encode(ShopConfig(on = true, directory = false, hours = allDay)))))
        assertEquals(listOf("super-la-esquina"), c.getAs("/v1/tienda-directorio").body<PubDirectory>().businesses.map { it.slug })
        // Nada de los clientes en el directorio (solo lo del negocio).
        val text = c.getAs("/v1/tienda-directorio?q=arroz").bodyAsText()
        assertFalse("809" in text || "@" in text, text)
        // Muchas búsquedas seguidas desde la misma dirección: se frena.
        var last: HttpResponse? = null
        repeat(45) { last = c.getAs("/v1/tienda-directorio?q=arroz", ip = "10.7.7.7") }
        assertEquals(HttpStatusCode.TooManyRequests, last!!.status)
    }

    private fun payOrder(html: String, code: String) = Regex("/v1/pago/t\\.$code/([A-Z0-9]+)/practica").find(html)!!.groupValues[1]

    @Test
    fun tarjetaAhoraRechazadoOtroIntentoAprobadoYVencido() = testApplication {
        val c = api()
        val s = c.business("super@esquina.com", "Súper La Esquina", "SUPER")
        val arroz = id(c.op(s, Op.SaveProduct(p("Arroz Selecto 10 lb", 59_000, 50.0), "Dueño")))
        val pollo = id(c.op(s, Op.SaveProduct(p("Pollo entero", 9_500, 40.0, "lb"), "Dueño")))
        c.op(s, Op.SaveSettings(mapOf("bookingSlug" to "super-la-esquina", "modDelivery" to "true", "deliveryZones" to zones("Los Mina" to 10_000), "payPractice" to "true",
            "shopConfig" to Shop.encode(ShopConfig(on = true, hours = allDay, cardNow = true, cardProvider = Payments.PRACTICE)))))
        val info: PubShop = c.getAs("/v1/tienda/super-la-esquina/datos").body()
        assertTrue(info.cardNow); assertEquals("Práctica", info.cardName); assertTrue(Shop.PAY_CARD_NOW in info.methods)
        val tok = Tienda(server).token("super-la-esquina", System.currentTimeMillis() - 10_000)
        // Lo que se pesa: "Tarjeta ahora" no se ofrece (se paga al recibir).
        val qp: PubShopQuote = c.postJson("/v1/tienda/super-la-esquina/cotizar", PubShopQuoteReq(listOf(ShopItemReq(pollo, 3.0)), "Los Mina")).body()
        assertFalse(qp.cardNow); assertEquals(ShopPay.WEIGHED_TEXT, qp.cardNote)
        val w = c.postJson("/v1/tienda/super-la-esquina/pedido", order(listOf(ShopItemReq(pollo, 3.0)), "8095550111", tok, Shop.PAY_CARD_NOW), ip = "10.0.1.1")
        assertEquals(HttpStatusCode.UnprocessableEntity, w.status); assertTrue("se pesan" in w.bodyAsText())
        // El pedido espera el pago: no llega al tablero.
        val repo = server.tenants.repo(s.biz)
        val placed: PubShopPlaced = c.postJson("/v1/tienda/super-la-esquina/pedido", order(listOf(ShopItemReq(arroz, 2.0)), "8095550142", tok, Shop.PAY_CARD_NOW), ip = "10.0.1.2").body()
        assertTrue(placed.pay); assertEquals("/v1/tienda/super-la-esquina/pagar/${placed.code}", placed.path)
        assertNull(repo.shopOrderByCode(placed.code)); assertTrue(repo.db.deliveryQueries.byUid("app-${placed.code}").executeAsOneOrNull() == null)
        // A la pasarela (la práctica): rechazada → el pedido sigue esperando y puede intentar otra vez.
        val page1 = c.getAs(placed.path)
        assertTrue("form-action 'self' https://pagos.azul.com.do" in page1.headers["Content-Security-Policy"]!!)
        val o1 = payOrder(page1.bodyAsText(), placed.code)
        val no = c.submitForm("/v1/pago/t.${placed.code}/$o1/practica", parameters { append("r", "no") })
        assertEquals(HttpStatusCode.Found, no.status)
        assertEquals("/pedidos/t/super-la-esquina/pago/${placed.code}?r=no", no.headers["Location"])
        assertEquals(HttpStatusCode.OK, c.getAs("/pedidos/t/super-la-esquina/pago/${placed.code}").status)
        // El regreso de un pago empezado antes de la actualización (…/t/…/pago/…) lleva a la dirección nueva.
        assertEquals("/pedidos/t/super-la-esquina/pago/${placed.code}?r=no", c.getAs("/t/super-la-esquina/pago/${placed.code}?r=no").headers["Location"])
        val st1: PubShopPay = c.getAs("/v1/tienda/super-la-esquina/pago/${placed.code}").body()
        assertEquals("pendiente", st1.state); assertEquals("El banco no aprobó el pago", st1.title); assertTrue(st1.canRetry); assertEquals(128_000, st1.amount)
        assertNull(repo.shopOrderByCode(placed.code))
        // Otro intento, aprobado: entra Nuevo y pagado con tarjeta.
        val o2 = payOrder(c.getAs(placed.path).bodyAsText(), placed.code)
        val ok = c.submitForm("/v1/pago/t.${placed.code}/$o2/practica", parameters { append("r", "ok") })
        assertEquals("/pedidos/t/super-la-esquina/pago/${placed.code}?r=ok", ok.headers["Location"])
        val o = repo.shopOrderByCode(placed.code)!!
        val d = repo.db.deliveryQueries.byId(o.deliveryId).executeAsOne()
        assertEquals(DeliveryOrigin.APP, d.origin); assertEquals(DeliveryStatus.NEW, d.status); assertEquals(DeliveryPay.ONLINE, d.pay); assertEquals(128_000, d.total)
        val pay = repo.db.paymentQueries.byId(o.paymentId!!).executeAsOne()
        assertEquals(Payments.APPROVED, pay.status); assertEquals(Payments.SHOP, pay.kind)
        val st2: PubShopPay = c.getAs("/v1/tienda/super-la-esquina/pago/${placed.code}").body()
        assertEquals("pagado", st2.state); assertEquals("/pedidos/t/super-la-esquina/p/${placed.code}", st2.path); assertEquals(d.number, st2.number)
        val track: PubShopOrder = c.getAs("/v1/tienda/super-la-esquina/p/${placed.code}").body()
        assertEquals("Pagado · tarjeta (en la app)", track.pay); assertEquals(0, track.due)
        // Un aviso repetido del banco no hace otro pedido.
        c.submitForm("/v1/pago/t.${placed.code}/$o2/practica", parameters { append("r", "ok") })
        assertEquals(1, repo.db.deliveryQueries.byUid("app-${placed.code}").executeAsList().size)
        // La página del banco ya no se abre para un pedido pagado.
        assertTrue("ya está pagado" in c.getAs(placed.path).bodyAsText())
        // Entregado: la venta va con tarjeta y lleva el cobro en línea.
        assertEquals(HttpStatusCode.OK, c.op(s, Op.ChargeDelivery(d.id, PaymentMethods.CASH, 0)).status)
        val sale = repo.db.saleQueries.selectById(repo.db.paymentQueries.byId(pay.id).executeAsOne().saleId!!).executeAsOne()
        assertEquals(PaymentMethods.CARD, sale.paymentMethod); assertEquals(128_000, sale.total)

        // Abandonado: a los 30 minutos vence y nunca llega al tablero.
        val p2: PubShopPlaced = c.postJson("/v1/tienda/super-la-esquina/pedido", order(listOf(ShopItemReq(arroz, 1.0)), "8095550143", tok, Shop.PAY_CARD_NOW), ip = "10.0.1.3").body()
        DriverManager.getConnection(baseUrl.replace(Regex("/[A-Za-z0-9_]+\\?"), "/$dbName?")).use { cn ->
            cn.createStatement().execute("UPDATE tienda_pago SET vence = now() - interval '1 minute' WHERE codigo = '${p2.code}'")
        }
        val st3: PubShopPay = c.getAs("/v1/tienda/super-la-esquina/pago/${p2.code}").body()
        assertEquals("vencido", st3.state); assertFalse(st3.canRetry)
        assertTrue("ya no espera pago" in c.getAs(p2.path).bodyAsText())
        assertNull(repo.shopOrderByCode(p2.code))
        // Sin la pasarela lista, "Tarjeta ahora" no se ofrece.
        c.op(s, Op.SaveSettings(mapOf("payPractice" to "false")))
        assertFalse(c.getAs("/v1/tienda/super-la-esquina/datos").body<PubShop>().methods.contains(Shop.PAY_CARD_NOW))
    }

    @Test
    fun puntosYFiaoDeLaCuentaVinculada() = testApplication {
        val c = api()
        val s = c.business("super@esquina.com", "Súper La Esquina", "SUPER")
        val arroz = id(c.op(s, Op.SaveProduct(p("Arroz Selecto 10 lb", 59_000, 50.0), "Dueño")))
        val maria = id(c.op(s, Op.SaveClient(null, "María Pérez", "809-555-0142", "maria@correo.com", "", "", "")))
        c.op(s, Op.SaveSettings(mapOf("bookingSlug" to "super-la-esquina", "modDelivery" to "true", "deliveryZones" to zones("Los Mina" to 10_000),
            "loyalty" to Loyalty.encode(Loyalty.Config(on = true, perAmount = 10_000, pointValue = 100, minRedeem = 200, expireMonths = 0)),
            "shopConfig" to Shop.encode(ShopConfig(on = true, hours = allDay, credit = true)))))
        c.op(s, Op.AdjustPoints(maria, 500, "Regalo"))
        val repo = server.tenants.repo(s.biz)
        // Sin cuenta: nada.
        assertFalse(c.getAs("/v1/tienda/super-la-esquina/mi-cuenta").body<PubShopMine>().linked)
        // Su cuenta con el correo confirmado: se vincula sola con la ficha del mismo correo.
        val ses: CliSession = c.postJson("/v1/clientes/registro", CliRegisterReq("María Pérez", "809-555-0142", "maria@correo.com", "Mostrador2026"), ip = "10.3.0.1").body()
        assertFalse(c.getAs("/v1/tienda/super-la-esquina/mi-cuenta", ses.token).body<PubShopMine>().linked) // sin confirmar el correo, no
        val code = mail.sent.last { it.first == "maria@correo.com" }.let { Regex("\\b(\\d{6})\\b").find(it.second)!!.groupValues[1] }
        assertEquals(HttpStatusCode.OK, c.postJson("/v1/clientes/verificar", CliCodeReq(code), ses.token, ip = "10.3.0.1").status)
        val mine: PubShopMine = c.getAs("/v1/tienda/super-la-esquina/mi-cuenta", ses.token).body()
        assertTrue(mine.linked); assertEquals("María", mine.client); assertEquals(500, mine.points); assertEquals(50_000, mine.pointsMoney)
        assertFalse(mine.credit) // sin crédito aprobado
        val link = repo.shopLinkOf(ses.me.id)!!
        assertEquals(maria, link.clientId); assertEquals(1L, link.auto); assertEquals("maria@correo.com", link.email)
        // "⭐ Ganarás N puntos" en el carrito.
        val q: PubShopQuote = c.postJson("/v1/tienda/super-la-esquina/cotizar", PubShopQuoteReq(listOf(ShopItemReq(arroz, 2.0)), "Los Mina")).body()
        assertEquals(12, q.earn)
        // "Usar mis puntos": aparta los que puede (500 = RD$500); el pedido va a su ficha.
        val tok = Tienda(server).token("super-la-esquina", System.currentTimeMillis() - 10_000)
        val r1: PubShopPlaced = c.postJson("/v1/tienda/super-la-esquina/pedido", order(listOf(ShopItemReq(arroz, 2.0)), "809-555-0142", tok, usePoints = true), ses.token, ip = "10.3.0.2").body()
        val o1 = repo.shopOrderByCode(r1.code)!!
        assertEquals(500, o1.points); assertEquals(maria, o1.clientId); assertEquals(0, repo.shopPointsAvailable(maria))
        val track: PubShopOrder = c.getAs("/v1/tienda/super-la-esquina/p/${r1.code}").body()
        assertEquals(500, track.points); assertEquals(128_000 - 50_000, track.due)
        // Rechazado: los puntos vuelven a estar disponibles.
        c.op(s, Op.RejectShopOrder(o1.deliveryId, "Estamos cerrando"))
        assertEquals(500, c.getAs("/v1/tienda/super-la-esquina/mi-cuenta", ses.token).body<PubShopMine>().points)
        // Otra vez, y entregado: se gastan al cobrar (el mensajero cobra solo lo que falta).
        val r2: PubShopPlaced = c.postJson("/v1/tienda/super-la-esquina/pedido", order(listOf(ShopItemReq(arroz, 2.0)), "809-555-0142", tok, usePoints = true), ses.token, ip = "10.3.0.3").body()
        val d2 = repo.shopOrderByCode(r2.code)!!.deliveryId
        assertEquals(HttpStatusCode.OK, c.op(s, Op.ChargeDelivery(d2, PaymentMethods.CASH, 0)).status)
        val sale = repo.db.saleQueries.selectById(repo.db.deliveryQueries.byId(d2).executeAsOne().saleId!!).executeAsOne()
        assertEquals(78_000, sale.received)
        assertEquals(-500, repo.db.pointMoveQueries.bySale(sale.id).executeAsList().filter { it.kind == Loyalty.USED }.sumOf { it.points })
        // Fiao: con crédito aprobado y dentro del límite; la nube lo revisa al pedir.
        val noCredit = c.postJson("/v1/tienda/super-la-esquina/pedido", order(listOf(ShopItemReq(arroz, 2.0)), "809-555-0150", tok, Shop.PAY_CREDIT), ses.token, ip = "10.3.0.4")
        assertEquals(HttpStatusCode.UnprocessableEntity, noCredit.status)
        c.op(s, Op.SaveClient(maria, "María Pérez", "809-555-0142", "maria@correo.com", "", "", "", creditLimit = 150_000))
        val m2: PubShopMine = c.getAs("/v1/tienda/super-la-esquina/mi-cuenta", ses.token).body()
        assertTrue(m2.credit); assertEquals(150_000, m2.creditAvailable)
        val over = c.postJson("/v1/tienda/super-la-esquina/pedido", order(listOf(ShopItemReq(arroz, 3.0)), "809-555-0151", tok, Shop.PAY_CREDIT), ses.token, ip = "10.3.0.5")
        assertEquals(HttpStatusCode.UnprocessableEntity, over.status); assertTrue("límite" in over.bodyAsText())
        val fiao: PubShopPlaced = c.postJson("/v1/tienda/super-la-esquina/pedido", order(listOf(ShopItemReq(arroz, 2.0)), "809-555-0152", tok, Shop.PAY_CREDIT), ses.token, ip = "10.3.0.6").body()
        val df = repo.db.deliveryQueries.byId(repo.shopOrderByCode(fiao.code)!!.deliveryId).executeAsOne()
        assertEquals(DeliveryPay.CREDIT, df.pay); assertEquals(maria, df.clientId)
        // Sin cuenta (o sin vínculo) no hay fiao.
        val guest = c.postJson("/v1/tienda/super-la-esquina/pedido", order(listOf(ShopItemReq(arroz, 2.0)), "829-555-0199", tok, Shop.PAY_CREDIT), ip = "10.3.0.7")
        assertEquals(HttpStatusCode.UnprocessableEntity, guest.status)
        // El negocio desvincula desde un equipo: ya no ve sus puntos (y la nube no lo vuelve a vincular sola).
        assertEquals(HttpStatusCode.OK, c.op(s, Op.LinkShopCustomer(ses.me.id, null)).status)
        assertFalse(c.getAs("/v1/tienda/super-la-esquina/mi-cuenta", ses.token).body<PubShopMine>().linked)
        // Vincular desde un equipo: la nube pone el correo de la cuenta (pidió aquí).
        assertEquals(HttpStatusCode.OK, c.op(s, Op.LinkShopCustomer(ses.me.id, maria)).status)
        val l2 = repo.shopLinkOf(ses.me.id)
        assertNotNull(l2); assertEquals("maria@correo.com", l2.email); assertEquals(1L, l2.verified); assertEquals(0L, l2.auto)
    }
}
