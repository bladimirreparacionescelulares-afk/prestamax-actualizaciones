package com.vitrinapos.server

import com.vitrinapos.data.CartLine
import com.vitrinapos.data.Delivery
import com.vitrinapos.data.DeliveryStatus
import com.vitrinapos.data.DeliveryZone
import com.vitrinapos.data.Op
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.Roles
import com.vitrinapos.data.Shop
import com.vitrinapos.data.ShopConfig
import com.vitrinapos.data.ShopItemReq
import com.vitrinapos.data.shopOrderByCode
import com.vitrinapos.net.ApiResponse
import com.vitrinapos.net.DeviceCredentials
import com.vitrinapos.net.Message
import com.vitrinapos.net.OpRequest
import com.vitrinapos.net.SignupRequest
import com.vitrinapos.net.TokenRequest
import com.vitrinapos.net.TokenResponse
import com.vitrinapos.net.UserLoginRequest
import com.vitrinapos.net.UserTokenResponse
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.delete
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
 * Vitrina Pedidos (fase 2): las cuentas de los clientes. Crear la cuenta y confirmar el correo, entrar, salir, olvidé mi
 * contraseña, borrar la cuenta y "Lo que guardamos de ti" (con cerrar otros equipos); direcciones y favoritos; el pedido con la cuenta (Mis pedidos, la tienda lo
 * ve verificado, bloquear también la cuenta); repetir con los precios de hoy; "Pedir sin cuenta" apagado y los límites.
 */
class ClientesTest {
    private val baseUrl = System.getenv("TEST_DATABASE_URL")!!
    private lateinit var dbName: String
    private lateinit var server: VitrinaServer
    private val mail = LogMailer()

    @BeforeTest
    fun setUp() {
        dbName = "vc_" + Secure.digits(10)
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
        return createClient { install(ContentNegotiation) { json(json) } }
    }

    private suspend inline fun <reified T> HttpClient.postJson(path: String, body: T, token: String? = null, user: String? = null, ip: String = "10.0.0.1"): HttpResponse =
        post(path) {
            contentType(ContentType.Application.Json); setBody(body)
            header("X-Forwarded-For", ip)
            token?.let { header("Authorization", "Bearer $it") }
            user?.let { header("X-Usuario", it) }
        }

    private suspend fun HttpClient.getWith(path: String, token: String?, ip: String = "10.0.0.1"): HttpResponse = get(path) {
        header("X-Forwarded-For", ip); token?.let { header("Authorization", "Bearer $it") }
    }

    private class Session(val biz: Long, val token: String, val user: String)

    private suspend fun HttpClient.business(email: String, name: String): Session {
        val c: DeviceCredentials = postJson("/v1/cuentas", SignupRequest(email, "Mostrador2026", "Bladimir", name, "SUPER", "1234", "Caja 1", "Android")).body()
        val t: TokenResponse = postJson("/v1/sesion/ficha", TokenRequest(c.deviceId, c.deviceSecret)).body()
        val admin = server.tenants.repo(c.businessId).db.appUserQueries.selectAll().executeAsList().single()
        val u: UserTokenResponse = postJson("/v1/sesion/usuario", UserLoginRequest(admin.id, "1234"), t.token).body()
        return Session(c.businessId, t.token, u.token)
    }

    private suspend fun HttpClient.op(s: Session, op: Op): HttpResponse = postJson("/v1/operaciones", OpRequest(Secure.token(8), op), s.token, s.user)

    private fun lastCode(to: String): String = mail.sent.last { it.first == to }.let { Regex("\\b(\\d{6})\\b").find(it.second)!!.groupValues[1] }

    private fun order(items: List<ShopItemReq>, phone: String, token: String) =
        PubShopOrderReq(items, "Los Mina", "María Pérez", phone, "Calle 5 #12, Los Mina", "Casa verde", null, null, Shop.PAY_CASH, 0, Shop.SWAP, token = token)

    @Test
    fun repetirJuntaLasNotasDeUnProducto() {
        // Una promoción partió el arroz en dos líneas (la nota va en la primera); lo que no es del catálogo no se repite.
        val arroz = CartLine(7, "Arroz", "", 2.0, 5_000, 0, true, null, false).copy(note = "Que no esté vencido")
        val old = Clientes.repeatItems(listOf(arroz, arroz.copy(qty = 1.0, price = 0, note = ""), CartLine(9, "Leche", "", 1.0, 9_500, 0, true, null, false).copy(note = "Bien fría"),
            CartLine(null, "Funda", "", 1.0, 500, 0, true, null, false).copy(note = "Grande")))
        assertEquals(listOf(ShopItemReq(7, 3.0, "Que no esté vencido"), ShopItemReq(9, 1.0, "Bien fría")), old.items)
        assertEquals(listOf("Funda"), old.noProduct)
        // Dos notas distintas del mismo producto se juntan, como en el carrito.
        assertEquals("Que no esté vencido, Maduros", Clientes.repeatItems(listOf(arroz, arroz.copy(note = "Maduros"))).items.single().note)
    }

    @Test
    fun cuentaPedidosYRepetir() = testApplication {
        val c = api()
        val s = c.business("super@esquina.com", "Súper La Esquina")
        fun id(r: HttpResponse) = kotlinx.coroutines.runBlocking { r.body<ApiResponse>().result.jsonPrimitive.long }
        fun p(n: String, price: Long, stock: Double) = ProductDraft(null, n, "", null, null, price / 2, price, stock, 0.0, "und", false, true, null, "")
        val arroz = id(c.op(s, Op.SaveProduct(p("Arroz Selecto 10 lb", 59_000, 50.0), "Dueño")))
        val aceite = id(c.op(s, Op.SaveProduct(p("Aceite Crisol 1 gl", 69_500, 20.0), "Dueño")))
        val leche = id(c.op(s, Op.SaveProduct(p("Leche Rica 1 L", 9_500, 30.0), "Dueño")))
        val cfg = ShopConfig(on = true, hours = List(7) { "00:00-24:00" })
        c.op(s, Op.SaveSettings(mapOf("bookingSlug" to "super-la-esquina", "shopConfig" to Shop.encode(cfg), "modDelivery" to "true", "deliveryFee" to "10000",
            "deliveryZones" to Delivery.encodeZones(listOf(DeliveryZone("Los Mina", 10_000))), "phone" to "809-555-0100")))
        val info: PubShop = c.get("/v1/tienda/super-la-esquina/datos").body()
        assertTrue(info.guest)
        val tok = Tienda(server).token("super-la-esquina", System.currentTimeMillis() - 10_000)

        // La app: la página, el manifiesto (instalar) y el service worker (solo la página, nunca los datos).
        val page = c.get("/pedidos")
        assertEquals(HttpStatusCode.OK, page.status)
        assertTrue(page.headers["Content-Security-Policy"]!!.contains("worker-src 'self'"))
        assertTrue(page.bodyAsText().contains("/pedidos/manifest.webmanifest") && !page.bodyAsText().contains("{{VERSION}}"))
        val mf = Json.parseToJsonElement(c.get("/pedidos/manifest.webmanifest").bodyAsText()).jsonObject
        assertEquals("/pedidos", mf["start_url"]!!.jsonPrimitive.content); assertEquals("/pedidos", mf["id"]!!.jsonPrimitive.content)
        // La app instalada cubre solo /pedidos: nunca todo el dominio (la guía de "Ayuda" en Vitrina POS se abría en Vitrina Pedidos).
        val scope = mf["scope"]!!.jsonPrimitive.content
        assertEquals("/pedidos", scope)
        for (path in listOf("/pedidos", "/pedidos#cuenta", "/pedidos/t/super-la-esquina", "/pedidos/t/super-la-esquina/p/ABCDEFGHJK")) assertTrue(path.startsWith(scope), path)
        for (path in listOf("/", "/guia", "/guia#2.1", "/sitio", "/panel/", "/equipo", "/tv", "/reservas/x", "/t/super-la-esquina")) assertFalse(path.startsWith(scope), path)
        assertEquals(HttpStatusCode.OK, c.get("/pedidos/t/super-la-esquina").status)
        val sw = c.get("/sw-pedidos.js").bodyAsText()
        assertTrue(sw.contains("'/v1/'") && sw.contains("vitrina-pedidos-") && !sw.contains("{{VERSION}}"))
        // El service worker se registra solo para /pedidos (y quita el de antes, que cubría todo el dominio).
        val js = c.get("/tienda-app/app.js").bodyAsText()
        assertTrue("register('/sw-pedidos.js', { scope: '/pedidos' })" in js && "scope: '/' " !in js && "unregister()" in js)
        assertFalse("indexOf('/t/') === 0" in sw)
        assertEquals(HttpStatusCode.OK, c.get("/tienda-app/icon-maskable-512.png").status)

        // Crear la cuenta: revisa los datos; el campo escondido lleno no crea nada.
        assertEquals(HttpStatusCode.BadRequest, c.postJson("/v1/clientes/registro", CliRegisterReq("María Pérez", "555", "maria@correo.com", "Mostrador2026"), ip = "10.1.0.1").status)
        assertEquals(HttpStatusCode.BadRequest, c.postJson("/v1/clientes/registro", CliRegisterReq("María Pérez", "809-555-0142", "maria@correo.com", "corta"), ip = "10.1.0.1").status)
        assertEquals(HttpStatusCode.BadRequest, c.postJson("/v1/clientes/registro", CliRegisterReq("María", "809-555-0142", "maria@correo.com", "Mostrador2026", website = "x"), ip = "10.1.0.1").status)
        val reg = c.postJson("/v1/clientes/registro", CliRegisterReq("María Pérez", "809-555-0142", "Maria@Correo.com ", "Mostrador2026"), ip = "10.1.0.1")
        assertEquals(HttpStatusCode.Created, reg.status, reg.bodyAsText())
        val ses: CliSession = reg.body()
        assertFalse(ses.me.verified); assertEquals("maria@correo.com", ses.me.email)
        // La contraseña se guarda protegida (PBKDF2, como la de los dueños) y la sesión solo con su huella.
        val stored = DriverManager.getConnection(baseUrl.replace(Regex("/[A-Za-z0-9_]+\\?"), "/$dbName?")).use { cn ->
            cn.createStatement().executeQuery("SELECT hash_contrasena, (SELECT ficha_hash FROM cliente_sesion LIMIT 1) FROM cliente").use { r -> r.next(); r.getString(1) to r.getString(2) }
        }
        assertTrue(stored.first.startsWith("pbkdf2$")); assertEquals(Secure.sha256(ses.token), stored.second)
        assertEquals(HttpStatusCode.Conflict, c.postJson("/v1/clientes/registro", CliRegisterReq("Otra", "809-555-0143", "maria@correo.com", "Mostrador2026"), ip = "10.1.0.1").status)
        // Sin confirmar el correo no pide con la cuenta.
        val unverified = c.postJson("/v1/tienda/super-la-esquina/pedido", order(listOf(ShopItemReq(arroz, 1.0)), "809-555-0142", tok), ses.token, ip = "10.1.0.2")
        assertEquals(HttpStatusCode.Forbidden, unverified.status)
        // Confirmar: el código equivocado no; el del correo sí.
        val code = lastCode("maria@correo.com")
        assertEquals(HttpStatusCode.BadRequest, c.postJson("/v1/clientes/verificar", CliCodeReq(if (code == "000000") "111111" else "000000"), ses.token).status)
        val v: CliMe = c.postJson("/v1/clientes/verificar", CliCodeReq(code), ses.token).body()
        assertTrue(v.verified)

        // Direcciones: guardar, cambiar y borrar (solo las suyas).
        var m: CliMe = c.postJson("/v1/clientes/direcciones", CliAddress(label = "Casa", address = "Calle 5 #12, Los Mina", reference = "Casa verde", zone = "Los Mina", lat = 18.48, lng = -69.85), ses.token).body()
        m = c.postJson("/v1/clientes/direcciones", CliAddress(label = "Trabajo", address = "Av. Venezuela #45"), ses.token).body()
        assertEquals(listOf("Casa", "Trabajo"), m.addresses.map { it.label }); assertEquals(18.48, m.addresses[0].lat)
        m = c.postJson("/v1/clientes/direcciones", m.addresses[1].copy(reference = "Edificio azul"), ses.token).body()
        assertEquals("Edificio azul", m.addresses[1].reference)
        val trabajo = m.addresses[1].id

        // Favoritos.
        m = c.postJson("/v1/clientes/favoritos", CliFavReq("super-la-esquina", true), ses.token).body()
        assertEquals(listOf("super-la-esquina"), m.favorites)

        // El pedido con la cuenta: queda en la cuenta, la tienda lo ve verificado, y sale en Mis pedidos.
        val items = listOf(ShopItemReq(arroz, 2.0, "Que no esté vencido"), ShopItemReq(aceite, 1.0), ShopItemReq(leche, 3.0, "Bien fría"))
        val r1 = c.postJson("/v1/tienda/super-la-esquina/pedido",
            order(items, "809-555-0142", tok).copy(ifMissing = Shop.CALL, note = "Toca el timbre del segundo piso"), ses.token, ip = "10.1.0.3")
        assertEquals(HttpStatusCode.OK, r1.status, r1.bodyAsText())
        val placed: PubShopPlaced = r1.body()
        assertTrue(placed.linked)
        val repo = server.tenants.repo(s.biz)
        val o = repo.shopOrderByCode(placed.code)!!
        assertEquals(ses.me.id, o.customerId); assertEquals(1L, o.verified)
        val orders: List<CliOrder> = c.getWith("/v1/clientes/pedidos", ses.token).body()
        assertEquals(1, orders.size)
        assertEquals("Súper La Esquina", orders[0].business); assertEquals(DeliveryStatus.NEW, orders[0].status); assertEquals(6, orders[0].items)
        assertEquals("/pedidos/t/super-la-esquina/p/${placed.code}", orders[0].path)
        // Un pedido sin cuenta no sale en la cuenta.
        c.postJson("/v1/tienda/super-la-esquina/pedido", order(items, "829-555-0001", tok), ip = "10.1.0.4").also { assertEquals(HttpStatusCode.OK, it.status, it.bodyAsText()) }
        assertEquals(1, c.getWith("/v1/clientes/pedidos", ses.token).body<List<CliOrder>>().size)

        // Entregado: Inicio muestra el favorito y "Repetir tu último pedido".
        val d = repo.db.deliveryQueries.byId(o.deliveryId).executeAsOne()
        assertEquals(HttpStatusCode.OK, c.op(s, Op.AcceptShopOrder(d.id, "40-60")).status)
        val junior = id(c.op(s, Op.SaveUser(null, "Junior Batista", "5678", Roles.COURIER, true)))
        assertEquals(HttpStatusCode.OK, c.op(s, Op.SaveCourier(junior, 0)).status)
        val moved = c.op(s, Op.MoveDelivery(d.id, DeliveryStatus.OUT, junior))
        assertEquals(HttpStatusCode.OK, moved.status, moved.bodyAsText())
        assertEquals(HttpStatusCode.OK, c.op(s, Op.ChargeDelivery(d.id, PaymentMethods.CASH, d.total)).status)
        val home: CliHome = c.getWith("/v1/clientes/inicio", ses.token).body()
        assertEquals(listOf("super-la-esquina"), home.favorites.map { it.slug }); assertTrue(home.favorites[0].open); assertTrue(home.favorites[0].favorite)
        assertEquals(orders[0].id, home.last!!.id); assertTrue(home.last!!.done)
        val cards: List<PubShopCard> = c.getWith("/v1/clientes/negocios?enlaces=super-la-esquina,no-existe,../x", null).body()
        assertEquals(listOf("Súper La Esquina"), cards.map { it.name })

        // Repetir: con los precios de hoy; lo que ya no hay se dice. La nota de cada producto, "Si algo no hay" y la nota
        // para el negocio vuelven como la última vez.
        repo.driver.execute(null, "UPDATE product SET price = 76000 WHERE id = $aceite", 0)
        repo.driver.execute(null, "UPDATE product SET stock = 0 WHERE id = $leche", 0)
        val rep: CliRepeat = c.postJson("/v1/clientes/repetir", CliRepeatReq(orders[0].id), ses.token).body()
        assertEquals("super-la-esquina", rep.slug); assertEquals("Los Mina", rep.zone)
        assertEquals(listOf(arroz to 2.0, aceite to 1.0), rep.items.map { it.productId to it.qty })
        assertEquals(listOf("Leche Rica 1 L"), rep.missing)
        assertEquals(listOf("Aceite Crisol 1 gl: antes RD$695, ahora RD$760"), rep.changed)
        assertEquals(118_000 + 76_000 + 10_000L, rep.total)
        assertEquals(listOf("Que no esté vencido", ""), rep.items.map { it.note })
        assertEquals(Shop.CALL, rep.ifMissing); assertEquals("Toca el timbre del segundo piso", rep.note)
        // Otro cliente no repite pedidos ajenos.
        val other: CliSession = c.postJson("/v1/clientes/registro", CliRegisterReq("Pedro Gómez", "829-555-0002", "pedro@correo.com", "Mostrador2026"), ip = "10.1.0.5").body()
        assertEquals(HttpStatusCode.NotFound, c.postJson("/v1/clientes/repetir", CliRepeatReq(orders[0].id), other.token).status)
        assertEquals(HttpStatusCode.NotFound, c.postJson("/v1/clientes/direcciones", CliAddress(id = trabajo, address = "Otra calle 1"), other.token).status)

        // "Pedir sin cuenta" apagado: sin cuenta no (401); con la cuenta sí.
        c.op(s, Op.SaveSettings(mapOf("shopConfig" to Shop.encode(cfg.copy(guest = false)))))
        assertFalse(c.get("/v1/tienda/super-la-esquina/datos").body<PubShop>().guest)
        val guest = c.postJson("/v1/tienda/super-la-esquina/pedido", order(listOf(ShopItemReq(arroz, 1.0)), "829-555-0003", tok), ip = "10.1.0.6")
        assertEquals(HttpStatusCode.Unauthorized, guest.status); assertTrue(Shop.ACCOUNT_NEEDED in guest.bodyAsText())
        val r2 = c.postJson("/v1/tienda/super-la-esquina/pedido", order(listOf(ShopItemReq(arroz, 1.0)), "809-555-0142", tok), ses.token, ip = "10.1.0.7")
        assertEquals(HttpStatusCode.OK, r2.status, r2.bodyAsText())

        // Bloquear el teléfono de un pedido con cuenta bloquea también la cuenta (aunque pida con otro número).
        val o2 = repo.shopOrderByCode(r2.body<PubShopPlaced>().code)!!
        assertEquals(HttpStatusCode.OK, c.op(s, Op.BlockShopPhone("809-555-0142", true, "María Pérez", "Prueba", customerId = o2.customerId)).status)
        val blocked = c.postJson("/v1/tienda/super-la-esquina/pedido", order(listOf(ShopItemReq(arroz, 1.0)), "849-555-0009", tok), ses.token, ip = "10.1.0.8")
        assertEquals(HttpStatusCode.UnprocessableEntity, blocked.status); assertTrue("esta cuenta" in blocked.bodyAsText(), blocked.bodyAsText())

        // "Lo que guardamos de ti": lo de la cuenta para verlo en una página (no un archivo que se baja; sin la contraseña).
        val data = c.getWith("/v1/clientes/mis-datos", ses.token)
        assertEquals(HttpStatusCode.OK, data.status); assertNull(data.headers["Content-Disposition"]); assertEquals("no-store", data.headers["Cache-Control"])
        val text = data.bodyAsText()
        assertFalse("pbkdf2" in text); assertFalse("ficha" in text); assertFalse(ses.token in text)
        val mine: CliMyData = json.decodeFromString(text)
        assertEquals("maria@correo.com", mine.email); assertTrue(mine.verified); assertTrue(mine.since > 0)
        assertTrue(mine.addresses.any { "Calle 5 #12" in it.address })
        assertEquals(listOf("Súper La Esquina"), mine.favorites.map { it.name })
        assertEquals(2, mine.ordersCount); assertEquals(2, mine.orders.size); assertTrue(mine.orders.all { it.business == "Súper La Esquina" })
        assertEquals(1, mine.devices.count { it.current }); assertTrue(mine.note.isNotBlank())

        // Borrar la cuenta: con la contraseña; la sesión deja de servir y el correo queda libre.
        assertEquals(HttpStatusCode.Unauthorized, c.postJson("/v1/clientes/borrar", CliPasswordReq("NoEsLaClave1"), ses.token).status)
        assertEquals(HttpStatusCode.OK, c.postJson("/v1/clientes/borrar", CliPasswordReq("Mostrador2026"), ses.token).status)
        assertEquals(HttpStatusCode.Unauthorized, c.getWith("/v1/clientes/yo", ses.token).status)
        assertEquals(HttpStatusCode.Created, c.postJson("/v1/clientes/registro", CliRegisterReq("María Pérez", "809-555-0142", "maria@correo.com", "Mostrador2026"), ip = "10.1.0.9").status)
        // El pedido sigue en el negocio (su contabilidad).
        assertNotNull(repo.shopOrderByCode(placed.code))
    }

    @Test
    fun loQueGuardamosDeTiYCerrarOtrosEquipos() = testApplication {
        val c = api()
        val android = "Mozilla/5.0 (Linux; Android 14; SM-A146M) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Mobile Safari/537.36"
        val windows = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Safari/537.36 Edg/131.0"
        suspend fun reg(name: String, phone: String, email: String, ip: String, ua: String): CliSession = c.post("/v1/clientes/registro") {
            contentType(ContentType.Application.Json); setBody(CliRegisterReq(name, phone, email, "Mostrador2026")); header("X-Forwarded-For", ip); header("User-Agent", ua)
        }.body()
        suspend fun login(email: String, ip: String, ua: String): CliSession = c.post("/v1/clientes/entrar") {
            contentType(ContentType.Application.Json); setBody(CliLoginReq(email, "Mostrador2026")); header("X-Forwarded-For", ip); header("User-Agent", ua)
        }.body()
        suspend fun close(id: String, token: String?, ip: String): HttpResponse = c.delete("/v1/clientes/equipos/$id") {
            header("X-Forwarded-For", ip); token?.let { header("Authorization", "Bearer $it") }
        }
        val cel = reg("Luis Peña", "809-555-0177", "luis@correo.com", "10.3.0.1", android)
        val pc = login("luis@correo.com", "10.3.0.2", windows)
        val otro = reg("Rosa Mejía", "829-555-0178", "rosa@correo.com", "10.3.0.3", android)

        // Sin sesión no hay nada.
        assertEquals(HttpStatusCode.Unauthorized, c.getWith("/v1/clientes/mis-datos", null).status)
        assertEquals(HttpStatusCode.Unauthorized, close("1", null, "10.3.0.9").status)

        // Lo que ve desde el celular: sus datos, nada todavía, y sus dos equipos con "Este equipo" marcado (primero).
        val d: CliMyData = c.getWith("/v1/clientes/mis-datos", cel.token).body()
        assertEquals("Luis Peña", d.name); assertEquals("809-555-0177", d.phone); assertFalse(d.verified)
        assertEquals(0, d.ordersCount); assertTrue(d.orders.isEmpty() && d.favorites.isEmpty() && d.addresses.isEmpty())
        assertEquals(listOf("Android · Chrome" to true, "Windows · Edge" to false), d.devices.map { it.name to it.current })
        val pcId = d.devices.single { !it.current }.id
        val celId = d.devices.single { it.current }.id
        // Desde la computadora, la marcada es la computadora.
        val fromPc: List<CliDevice> = c.getWith("/v1/clientes/equipos", pc.token).body()
        assertEquals(pcId, fromPc.single { it.current }.id)

        // El de ahora no se cierra aquí (es "Salir de mi cuenta").
        val self = close("$celId", cel.token, "10.3.0.1")
        assertEquals(HttpStatusCode.BadRequest, self.status); assertTrue("Salir de mi cuenta" in self.bodyAsText())
        assertEquals(HttpStatusCode.OK, c.getWith("/v1/clientes/yo", cel.token).status)

        // Otra cuenta no puede cerrar los equipos de Luis (ni con el número correcto): como si no existiera.
        assertEquals(HttpStatusCode.NotFound, close("$pcId", otro.token, "10.3.0.3").status)
        assertEquals(HttpStatusCode.OK, c.getWith("/v1/clientes/yo", pc.token).status)
        assertEquals(HttpStatusCode.NotFound, close("abc", cel.token, "10.3.0.1").status)

        // Luis cierra la computadora: esa sesión deja de servir; el celular sigue.
        val closed = close("$pcId", cel.token, "10.3.0.1")
        assertEquals(HttpStatusCode.OK, closed.status)
        assertEquals(listOf(celId), closed.body<List<CliDevice>>().map { it.id })
        assertEquals(HttpStatusCode.Unauthorized, c.getWith("/v1/clientes/yo", pc.token).status)
        assertEquals(HttpStatusCode.OK, c.getWith("/v1/clientes/yo", cel.token).status)
        // Otra vez el mismo: ya no está.
        assertEquals(HttpStatusCode.NotFound, close("$pcId", cel.token, "10.3.0.1").status)

        // Las sesiones vencidas no salen en la lista.
        val pc2 = login("luis@correo.com", "10.3.0.4", windows)
        DriverManager.getConnection(baseUrl.replace(Regex("/[A-Za-z0-9_]+\\?"), "/$dbName?")).use { cn ->
            cn.prepareStatement("UPDATE cliente_sesion SET vence = now() - interval '1 day' WHERE ficha_hash = ?").use { it.setString(1, Secure.sha256(pc2.token)); it.executeUpdate() }
        }
        assertEquals(listOf(celId), c.getWith("/v1/clientes/equipos", cel.token).body<List<CliDevice>>().map { it.id })

        // Límite: muchos intentos de cerrar seguidos (aunque cambie la dirección) se frenan.
        var last: HttpResponse? = null
        repeat(12) { last = close("999999$it", cel.token, "10.3.1.$it") }
        assertEquals(HttpStatusCode.TooManyRequests, last!!.status)
    }

    @Test
    fun entrarSalirOlvideYLimites() = testApplication {
        val c = api()
        val ses: CliSession = c.postJson("/v1/clientes/registro", CliRegisterReq("Ana Díaz", "809-555-0199", "ana@correo.com", "Mostrador2026"), ip = "10.2.0.1").body()
        // Entrar: con la contraseña equivocada no; bien sí (otra sesión).
        assertEquals(HttpStatusCode.Unauthorized, c.postJson("/v1/clientes/entrar", CliLoginReq("ana@correo.com", "Otra2026x"), ip = "10.2.0.2").status)
        assertEquals(HttpStatusCode.Unauthorized, c.postJson("/v1/clientes/entrar", CliLoginReq("nadie@correo.com", "Mostrador2026"), ip = "10.2.0.2").status)
        val s2: CliSession = c.postJson("/v1/clientes/entrar", CliLoginReq(" ANA@correo.com", "Mostrador2026"), ip = "10.2.0.2").body()
        assertEquals("Ana Díaz", s2.me.name)
        // Salir cierra esa sesión (la otra sigue).
        assertEquals(HttpStatusCode.OK, c.postJson("/v1/clientes/salir", Message(), s2.token, ip = "10.2.0.2").status)
        assertEquals(HttpStatusCode.Unauthorized, c.getWith("/v1/clientes/yo", s2.token).status)
        assertEquals(HttpStatusCode.OK, c.getWith("/v1/clientes/yo", ses.token).status)
        // Una ficha inventada no entra.
        assertEquals(HttpStatusCode.Unauthorized, c.getWith("/v1/clientes/yo", "vp_" + Secure.token(32)).status)

        // Olvidé mi contraseña: la misma respuesta exista o no la cuenta; el código cambia la contraseña y cierra las sesiones.
        val a: Message = c.postJson("/v1/clientes/olvide", CliEmailReq("nadie@correo.com"), ip = "10.2.0.3").body()
        val b: Message = c.postJson("/v1/clientes/olvide", CliEmailReq("ana@correo.com"), ip = "10.2.0.4").body()
        assertEquals(a.message, b.message)
        val code = lastCode("ana@correo.com")
        assertTrue(mail.sent.last().second.contains("contraseña"))
        assertEquals(HttpStatusCode.BadRequest, c.postJson("/v1/clientes/restablecer", CliResetReq("ana@correo.com", code, "corta"), ip = "10.2.0.5").status)
        val reset: CliSession = c.postJson("/v1/clientes/restablecer", CliResetReq("ana@correo.com", code, "Nueva2027"), ip = "10.2.0.5").body()
        assertTrue(reset.me.verified)
        assertEquals(HttpStatusCode.Unauthorized, c.getWith("/v1/clientes/yo", ses.token).status)
        // El código ya se usó.
        assertEquals(HttpStatusCode.BadRequest, c.postJson("/v1/clientes/restablecer", CliResetReq("ana@correo.com", code, "Otra2028x"), ip = "10.2.0.5").status)
        assertEquals(HttpStatusCode.OK, c.postJson("/v1/clientes/entrar", CliLoginReq("ana@correo.com", "Nueva2027"), ip = "10.2.0.6").status)
        // Cada código aguanta 5 intentos.
        c.postJson("/v1/clientes/olvide", CliEmailReq("ana@correo.com"), ip = "10.2.0.7")
        val good = lastCode("ana@correo.com")
        val bad = if (good == "000000") "111111" else "000000"
        repeat(5) { c.postJson("/v1/clientes/restablecer", CliResetReq("ana@correo.com", bad, "Nueva2029"), ip = "10.2.1.$it") }
        assertEquals(HttpStatusCode.BadRequest, c.postJson("/v1/clientes/restablecer", CliResetReq("ana@correo.com", good, "Nueva2029"), ip = "10.2.0.8").status)

        // Límites: entrar muchas veces desde la misma dirección, crear muchas cuentas y pedir muchos códigos.
        var last: HttpResponse? = null
        repeat(11) { last = c.postJson("/v1/clientes/entrar", CliLoginReq("ana@correo.com", "Mala2026x"), ip = "10.2.9.9") }
        assertEquals(HttpStatusCode.TooManyRequests, last!!.status)
        repeat(6) { i -> last = c.postJson("/v1/clientes/registro", CliRegisterReq("Cliente $i", "809-555-01$i$i", "c$i@correo.com", "Mostrador2026"), ip = "10.2.8.8") }
        assertEquals(HttpStatusCode.TooManyRequests, last!!.status)
        repeat(4) { last = c.postJson("/v1/clientes/olvide", CliEmailReq("ana@correo.com"), ip = "10.2.7.7") }
        assertEquals(HttpStatusCode.TooManyRequests, last!!.status)
        // Sin sesión, lo de la cuenta pide entrar.
        assertEquals(HttpStatusCode.Unauthorized, c.getWith("/v1/clientes/pedidos", null).status)
        assertNull(mail.sent.firstOrNull { it.second.contains("Mala2026x") })
    }
}
