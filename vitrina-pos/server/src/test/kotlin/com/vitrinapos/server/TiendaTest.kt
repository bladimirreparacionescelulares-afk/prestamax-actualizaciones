package com.vitrinapos.server

import com.vitrinapos.data.Delivery
import com.vitrinapos.data.DeliveryOrigin
import com.vitrinapos.data.DeliveryStatus
import com.vitrinapos.data.DeliveryZone
import com.vitrinapos.data.Op
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.PromoDraft
import com.vitrinapos.data.Promotions
import com.vitrinapos.data.Roles
import com.vitrinapos.data.Shop
import com.vitrinapos.data.ShopConfig
import com.vitrinapos.data.ShopItemReq
import com.vitrinapos.data.shopOrderByCode
import com.vitrinapos.data.shopQuote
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
import kotlin.test.assertTrue

/** Vitrina Pedidos (fase 1): la página de cada negocio, el carrito igual que la caja, el pedido con sus reglas y el seguimiento. */
class TiendaTest {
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

    private val allDay = ShopConfig(on = true, hours = List(7) { "00:00-24:00" }, minimum = 20_000, transfer = true, transferInfo = "Banreservas 960-1234567")

    private fun order(items: List<ShopItemReq>, phone: String, token: String, zone: String = "Los Mina", pay: String = Shop.PAY_CASH, website: String = "", photo: String = "") =
        PubShopOrderReq(items, zone, "María Pérez", phone, "Calle 5 #12, Los Mina", "Casa verde", 18.4861, -69.8572, pay, 300_000, Shop.SWAP, "El pollo en presas",
            photo = photo, website = website, token = token)

    @Test
    fun notaPorProductoEnElPedido() = testApplication {
        val c = api()
        val s = c.business("carnes@esquina.com", "Súper La Esquina", "SUPER")
        fun id(r: HttpResponse) = kotlinx.coroutines.runBlocking { r.body<ApiResponse>().result.jsonPrimitive.long }
        fun p(n: String, price: Long, unit: String = "und") = ProductDraft(null, n, "", null, null, price / 2, price, 50.0, 0.0, unit, false, true, null, "")
        val pollo = id(c.op(s, Op.SaveProduct(p("Pollo entero", 9_500, "lb"), "Dueño")))
        val res = id(c.op(s, Op.SaveProduct(p("Res para guisar", 26_000), "Dueño")))
        val arroz = id(c.op(s, Op.SaveProduct(p("Arroz Selecto 10 lb", 59_000), "Dueño")))
        val settings = mapOf("bookingSlug" to "super-la-esquina", "shopConfig" to Shop.encode(allDay), "modDelivery" to "true", "deliveryFee" to "10000",
            "deliveryZones" to Delivery.encodeZones(listOf(DeliveryZone("Los Mina", 10_000))))
        assertEquals(HttpStatusCode.OK, c.op(s, Op.SaveSettings(settings)).status)
        // La página trae la nota de cada producto (la hoja, el carrito y el seguimiento).
        val js = c.get("/tienda-app/app.js").bodyAsText()
        for (t in listOf("Nota para la tienda", "(opcional)", "+ Agregar nota", "Picado en presas", "Sin pellejo", "Bien limpio", "Maduro", "Verde", "Bien empacado", "📝 "))
            assertTrue(t in js, t)
        // Cotizar devuelve la nota limpia de cada línea.
        val items = listOf(ShopItemReq(pollo, 4.0, "Picado en presas,\n\tsin pellejo\u0007"), ShopItemReq(res, 2.0, "  En cuadritos  "), ShopItemReq(arroz, 1.0))
        val q: PubShopQuote = c.postJson("/v1/tienda/super-la-esquina/cotizar", PubShopQuoteReq(items, "Los Mina")).body()
        assertEquals(listOf("Picado en presas, sin pellejo", "En cuadritos", ""), q.lines.map { it.note })
        // El pedido: la nota queda en cada línea del pedido (limpia y hasta 120 letras).
        val tok = Tienda(server).token("super-la-esquina", System.currentTimeMillis() - 10_000)
        val long = items + ShopItemReq(arroz, 0.0)
        val r = c.postJson("/v1/tienda/super-la-esquina/pedido", order(long.map { if (it.productId == arroz) it.copy(note = "x".repeat(400)) else it }, "809-555-0142", tok))
        assertEquals(HttpStatusCode.OK, r.status, r.bodyAsText())
        val placed: PubShopPlaced = r.body()
        val repo = server.tenants.repo(s.biz)
        val d = repo.db.deliveryQueries.byId(repo.shopOrderByCode(placed.code)!!.deliveryId).executeAsOne()
        val lines = Delivery.items(d.items)
        assertEquals("Picado en presas, sin pellejo", lines.single { it.productId == pollo }.note)
        assertEquals("En cuadritos", lines.single { it.productId == res }.note)
        assertEquals(Shop.NOTE_MAX, lines.single { it.productId == arroz }.note.length)
        // Llega a los equipos con el pedido (en sus líneas).
        val changes: ApiResponse = c.get("/v1/cambios?desde=0") { header("Authorization", "Bearer ${s.token}"); header("X-Usuario", s.user) }.body()
        assertTrue(changes.changes.any { it.t == "delivery" && it.row!!["items"]?.jsonPrimitive?.content?.contains("En cuadritos") == true })
        // El seguimiento muestra la nota de cada producto.
        val st: PubShopOrder = c.get("/v1/tienda/super-la-esquina/p/${placed.code}").body()
        assertEquals("Picado en presas, sin pellejo", st.lines.single { it.id == pollo }.note)
        assertEquals("En cuadritos", st.lines.single { it.id == res }.note)
        // Al cobrarlo, la nota pasa al detalle de la línea de la venta (sin la facturación electrónica, el RNC no cambia nada).
        assertEquals(HttpStatusCode.OK, c.op(s, Op.WeighDelivery(d.id, mapOf(Delivery.parseWeigh(d.weigh).single() to 4.2))).status)
        val charged = c.op(s, Op.ChargeDelivery(d.id, PaymentMethods.CASH, 0, fiscal = com.vitrinapos.data.FiscalChoice(31, "131456782", "Colmado Méndez SRL")))
        assertEquals(HttpStatusCode.OK, charged.status, charged.bodyAsText())
        val sale = repo.db.deliveryQueries.byId(d.id).executeAsOne().saleId!!
        assertEquals("En cuadritos", repo.db.saleQueries.itemsBySale(sale).executeAsList().single { it.productId == res }.detail)
        assertTrue(repo.db.fiscalQueries.docBySale(sale).executeAsList().isEmpty())
    }

    @Test
    fun paginaCarritoPedidoYSeguimiento() = testApplication {
        val c = api()
        val s = c.business("super@esquina.com", "Súper La Esquina", "SUPER")
        fun id(r: HttpResponse) = kotlinx.coroutines.runBlocking { r.body<ApiResponse>().result.jsonPrimitive.long }
        fun p(n: String, price: Long, stock: Double, unit: String = "und") = ProductDraft(null, n, "", null, null, price / 2, price, stock, 0.0, unit, false, true, null, "")
        val arroz = id(c.op(s, Op.SaveProduct(p("Arroz Selecto 10 lb", 59_000, 50.0), "Dueño")))
        val malta = id(c.op(s, Op.SaveProduct(p("Malta Morena 12 oz", 4_500, 100.0), "Dueño")))
        val pollo = id(c.op(s, Op.SaveProduct(p("Pollo entero", 9_500, 40.0, "lb"), "Dueño")))
        val corte = id(c.op(s, Op.SaveProduct(p("Corte de pelo", 30_000, 0.0).copy(isService = true, trackStock = false), "Dueño")))
        assertEquals(HttpStatusCode.OK, c.op(s, Op.SavePromo(PromoDraft(name = "Malta 3x2", kind = Promotions.XY, productIds = listOf(malta), buy = 3, pay = 2), "Dueño")).status)

        // Apagado: el enlace no existe.
        assertEquals(HttpStatusCode.NotFound, c.get("/v1/tienda/super-la-esquina/datos").status)
        val settings = mapOf("bookingSlug" to "super-la-esquina", "shopConfig" to Shop.encode(allDay), "modDelivery" to "true", "deliveryFee" to "10000",
            "deliveryZones" to Delivery.encodeZones(listOf(DeliveryZone("Los Mina", 10_000), DeliveryZone("Alma Rosa", 20_000))), "phone" to "809-555-0100")
        val saved = c.op(s, Op.SaveSettings(settings))
        assertEquals(HttpStatusCode.OK, saved.status, saved.bodyAsText())

        // La página y sus datos (sin los servicios).
        // La página vive dentro de /pedidos (el alcance de la app instalada).
        val page = c.get("/pedidos/t/super-la-esquina")
        assertEquals(HttpStatusCode.OK, page.status)
        assertTrue("/tienda-app/app.js" in page.bodyAsText() && page.headers["Content-Security-Policy"]!!.contains("script-src 'self'"))
        for (sub in listOf("/", "/p/ABCDEFGHJK", "/pago/ABCDEFGHJK", "/privacidad", "/terminos", "/ayuda"))
            assertEquals(HttpStatusCode.OK, c.get("/pedidos/t/super-la-esquina$sub").status, sub)
        assertEquals(HttpStatusCode.OK, c.get("/tienda-app/app.js").status)
        assertTrue(c.get("/pedidos/t/super-la-esquina/manifest.webmanifest").bodyAsText().contains("\"start_url\":\"/pedidos/t/super-la-esquina\""))
        assertTrue(c.get("/t/super-la-esquina/manifest.webmanifest").bodyAsText().contains("\"scope\":\"/pedidos/t/super-la-esquina\""))
        // El enlace corto de siempre (WhatsApp, el QR impreso) y los enlaces viejos del seguimiento y del pago siguen sirviendo:
        // llevan a la misma dirección dentro de /pedidos (con lo que traen después del "?").
        val raw = createClient { followRedirects = false }
        for ((old, new) in listOf("/t/super-la-esquina" to "/pedidos/t/super-la-esquina", "/t/super-la-esquina/" to "/pedidos/t/super-la-esquina/",
            "/t/super-la-esquina?q=arroz" to "/pedidos/t/super-la-esquina?q=arroz", "/t/super-la-esquina/p/ABCDEFGHJK" to "/pedidos/t/super-la-esquina/p/ABCDEFGHJK",
            "/t/super-la-esquina/pago/ABCDEFGHJK?r=ok" to "/pedidos/t/super-la-esquina/pago/ABCDEFGHJK?r=ok", "/t/super-la-esquina/privacidad" to "/pedidos/t/super-la-esquina/privacidad",
            "/t/super-la-esquina/terminos" to "/pedidos/t/super-la-esquina/terminos", "/t/super-la-esquina/ayuda" to "/pedidos/t/super-la-esquina/ayuda")) {
            val r = raw.get(old)
            assertEquals(HttpStatusCode.Found, r.status, old); assertEquals(new, r.headers["Location"], old)
        }
        assertEquals(HttpStatusCode.OK, c.get("/t/super-la-esquina/p/ABCDEFGHJK").status)
        val info: PubShop = c.get("/v1/tienda/super-la-esquina/datos").body()
        assertEquals("Súper La Esquina", info.name)
        assertTrue(info.open)
        assertEquals(listOf("Arroz Selecto 10 lb", "Malta Morena 12 oz", "Pollo entero"), info.products.map { it.name }.sorted())
        assertFalse(info.products.any { it.id == corte })
        assertEquals("3x2", info.products.first { it.id == malta }.badge)
        assertTrue(info.products.first { it.id == pollo }.weighed)
        assertEquals(listOf("Los Mina", "Alma Rosa"), info.zones.map { it.name })
        assertEquals(listOf(Shop.PAY_CASH, Shop.PAY_CARD, Shop.PAY_TRANSFER), info.methods)
        assertTrue(info.promos.single().text.contains("Malta Morena 12 oz: lleva 3, paga 2"), info.promos.toString())

        // Cotizar: lo mismo que calcula el núcleo (el de la caja).
        val items = listOf(ShopItemReq(arroz, 2.0), ShopItemReq(malta, 3.0), ShopItemReq(pollo, 4.0))
        val q: PubShopQuote = c.postJson("/v1/tienda/super-la-esquina/cotizar", PubShopQuoteReq(items, "Los Mina")).body()
        val core = server.tenants.repo(s.biz).shopQuote(items, "Los Mina")
        assertEquals(core.total, q.total)
        assertEquals(118_000 + 9_000 + 38_000 + 10_000L, q.total)
        assertEquals(4_500, q.savings); assertTrue(q.approx); assertEquals("40–60 min", q.eta)
        assertEquals("Lleva 3, paga 2 · −RD$45", q.lines.first { it.id == malta }.label)

        // Contra robots: la ficha recién dada o el campo escondido lleno no piden.
        assertEquals(HttpStatusCode.BadRequest, c.postJson("/v1/tienda/super-la-esquina/pedido", order(items, "8095550142", info.token)).status)
        val tok = Tienda(server).token("super-la-esquina", System.currentTimeMillis() - 10_000)
        assertEquals(HttpStatusCode.BadRequest, c.postJson("/v1/tienda/super-la-esquina/pedido", order(items, "8095550142", tok, website = "spam")).status)
        // Mínimo y zona.
        val small = c.postJson("/v1/tienda/super-la-esquina/pedido", order(listOf(ShopItemReq(malta, 1.0)), "8095550001", tok), ip = "10.0.0.2")
        assertEquals(HttpStatusCode.UnprocessableEntity, small.status); assertTrue("mínimo" in small.bodyAsText())
        assertEquals(HttpStatusCode.UnprocessableEntity, c.postJson("/v1/tienda/super-la-esquina/pedido", order(items, "8095550002", tok, zone = ""), ip = "10.0.0.3").status)

        // El pedido: entra como pedido a domicilio (Nuevo, 📱 Vitrina Pedidos) y llega a los equipos con los cambios.
        val r1 = c.postJson("/v1/tienda/super-la-esquina/pedido", order(items, "809-555-0142", tok), ip = "10.0.0.4")
        assertEquals(HttpStatusCode.OK, r1.status, r1.bodyAsText())
        val placed: PubShopPlaced = r1.body()
        assertEquals("/pedidos/t/super-la-esquina/p/${placed.code}", placed.path)
        val repo = server.tenants.repo(s.biz)
        val o = repo.shopOrderByCode(placed.code)!!
        val d = repo.db.deliveryQueries.byId(o.deliveryId).executeAsOne()
        assertEquals(DeliveryOrigin.APP, d.origin); assertEquals(DeliveryStatus.NEW, d.status); assertEquals(q.total, d.total)
        assertTrue(Delivery.coordsIn(d.mapLink) != null)
        val changes: ApiResponse = c.get("/v1/cambios?desde=0") { header("Authorization", "Bearer ${s.token}"); header("X-Usuario", s.user) }.body()
        assertTrue(changes.changes.any { it.t == "delivery" && it.row!!["origin"]?.jsonPrimitive?.content == DeliveryOrigin.APP })
        assertTrue(changes.changes.any { it.t == "shopOrder" && it.row!!["code"]?.jsonPrimitive?.content == placed.code })

        // Un teléfono nuevo: un solo pedido abierto que paga al recibir.
        val second = c.postJson("/v1/tienda/super-la-esquina/pedido", order(items, "8095550142", tok), ip = "10.0.0.5")
        assertEquals(HttpStatusCode.UnprocessableEntity, second.status); assertTrue("Ya tienes un pedido abierto" in second.bodyAsText())

        // El seguimiento: solo el primer nombre; se actualiza al aceptar, al salir y al entregar.
        suspend fun status(): PubShopOrder = c.get("/v1/tienda/super-la-esquina/p/${placed.code}").body()
        val st0 = status()
        assertEquals("María", st0.firstName); assertEquals("now", st0.steps[0].state); assertEquals("Total aprox.", st0.totalLabel)
        assertFalse(c.get("/v1/tienda/super-la-esquina/p/${placed.code}").bodyAsText().contains("Pérez"))
        assertFalse(c.get("/v1/tienda/super-la-esquina/p/${placed.code}").bodyAsText().contains("555-0142"))
        assertEquals(HttpStatusCode.NotFound, c.get("/v1/tienda/super-la-esquina/p/ZZZZZZZZZZ").status)
        assertEquals(HttpStatusCode.OK, c.op(s, Op.AcceptShopOrder(d.id, "40-60")).status)
        val st1 = status()
        assertEquals(DeliveryStatus.PREP, st1.status); assertEquals("ok", st1.steps[0].state); assertEquals("now", st1.steps[1].state)
        assertTrue(st1.subtitle.contains("40 a 60 min"), st1.subtitle)
        // La hora en que llega, en horas del reloj ("4:50 – 5:05 p. m."), desde que lo aceptaron.
        assertTrue(Regex("\\d{1,2}:\\d{2}( [ap]\\. m\\.)? – \\d{1,2}:\\d{2} [ap]\\. m\\.").matches(st1.arrive), st1.arrive)
        assertEquals("", st0.arrive)
        // Pesar, salir con el mensajero (con su ubicación) y entregar.
        val junior = id(c.op(s, Op.SaveUser(null, "Junior Batista", "5678", Roles.COURIER, true)))
        assertEquals(HttpStatusCode.OK, c.op(s, Op.SaveCourier(junior, 0, shareLocation = true)).status)
        assertEquals(HttpStatusCode.OK, c.op(s, Op.WeighDelivery(d.id, mapOf(Delivery.parseWeigh(d.weigh).single() to 4.2))).status)
        assertEquals(HttpStatusCode.OK, c.op(s, Op.MoveDelivery(d.id, DeliveryStatus.OUT, junior)).status)
        repo.applyLocal(Op.DeliveryLocation(d.id, 18.48, -69.86, System.currentTimeMillis(), junior))
        val st2 = status()
        assertEquals("¡Va en camino!", st2.title); assertEquals("Junior", st2.courier); assertTrue(st2.where.startsWith("https://www.google.com/maps"))
        assertEquals("Lleva tu cambio de RD$3,000", st2.courierNote); assertEquals("Total final (ya pesado)", st2.totalLabel)
        assertEquals(st1.arrive, st2.arrive); assertEquals("SUPER", st2.category)
        assertEquals(HttpStatusCode.OK, c.op(s, Op.ChargeDelivery(d.id, PaymentMethods.CASH, 300_000)).status)
        val st3 = status()
        assertEquals(DeliveryStatus.DONE, st3.status); assertTrue(st3.done); assertTrue(st3.steps.all { it.state == "ok" })

        // Ya recibió un pedido: no es nuevo, puede tener otro abierto. Rechazado, el cliente ve el motivo.
        val r2: PubShopPlaced = c.postJson("/v1/tienda/super-la-esquina/pedido", order(items, "8095550142", tok), ip = "10.0.0.6").body()
        val d2 = repo.shopOrderByCode(r2.code)!!.deliveryId
        assertEquals(HttpStatusCode.OK, c.op(s, Op.RejectShopOrder(d2, "Estamos cerrando")).status)
        val rej: PubShopOrder = c.get("/v1/tienda/super-la-esquina/p/${r2.code}").body()
        assertEquals("Estamos cerrando", rej.subtitle); assertTrue(rej.done)

        // Bloqueado: no puede pedir.
        assertEquals(HttpStatusCode.OK, c.op(s, Op.BlockShopPhone("829-555-0001", true, "Pedro", "No recibió")).status)
        val blocked = c.postJson("/v1/tienda/super-la-esquina/pedido", order(items, "8295550001", tok), ip = "10.0.0.7")
        assertEquals(HttpStatusCode.UnprocessableEntity, blocked.status); assertTrue("no está recibiendo pedidos de este número" in blocked.bodyAsText())

        // Transferencia: primero la foto del comprobante (solo fotos de verdad) y después el pedido.
        val notPhoto = c.post("/v1/tienda/super-la-esquina/comprobante") { setBody(ByteArray(500) { 1 }); header("X-Forwarded-For", "10.0.0.8") }
        assertEquals(HttpStatusCode.UnsupportedMediaType, notPhoto.status)
        val jpg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte()) + ByteArray(400)
        val up: PubShopPhoto = c.post("/v1/tienda/super-la-esquina/comprobante") { setBody(jpg); header("X-Forwarded-For", "10.0.0.8") }.body()
        val tr = c.postJson("/v1/tienda/super-la-esquina/pedido", order(items, "8295550009", tok, pay = Shop.PAY_TRANSFER, photo = up.name), ip = "10.0.0.9")
        assertEquals(HttpStatusCode.OK, tr.status, tr.bodyAsText())
        assertEquals(up.name, repo.shopOrderByCode(tr.body<PubShopPlaced>().code)!!.payPhoto)

        // Muchos pedidos desde la misma dirección: se frena.
        var last: HttpResponse? = null
        repeat(8) { i -> last = c.postJson("/v1/tienda/super-la-esquina/pedido", order(items, "82955510$i$i", tok), ip = "10.9.9.9") }
        assertEquals(HttpStatusCode.TooManyRequests, last!!.status)

        // Cerrado (hoy sin horario): no se reciben pedidos.
        val today = com.vitrinapos.data.Time.local(System.currentTimeMillis()).date.dayOfWeek.ordinal
        c.op(s, Op.SaveSettings(mapOf("shopConfig" to Shop.encode(allDay.copy(hours = allDay.hours.mapIndexed { i, h -> if (i == today) "" else h })))))
        val closedInfo: PubShop = c.get("/v1/tienda/super-la-esquina/datos").body()
        assertFalse(closedInfo.open)
        val closed = c.postJson("/v1/tienda/super-la-esquina/pedido", order(items, "8295550099", tok), ip = "10.0.0.10")
        assertEquals(HttpStatusCode.UnprocessableEntity, closed.status); assertTrue("cerrado" in closed.bodyAsText())
        assertNotNull(closedInfo.hours)
    }
}
