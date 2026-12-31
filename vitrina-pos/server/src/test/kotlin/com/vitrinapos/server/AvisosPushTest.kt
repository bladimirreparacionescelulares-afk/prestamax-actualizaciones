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
import com.vitrinapos.data.lines
import com.vitrinapos.data.shopOrderByCode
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
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import java.nio.file.Files
import java.security.KeyPair
import java.security.interfaces.ECPublicKey
import java.sql.DriverManager
import java.util.Collections
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** "Avísame en este celular": el cifrado de Web Push (RFC 8291), VAPID (RFC 8292), suscribirse y los avisos al cambiar el pedido. */
class AvisosPushTest {

    // ---------- El cifrado (sin base de datos) ----------

    private fun keyPair(priv: String, pub: String) = KeyPair(WebPush.publicKey(WebPush.unb64(pub)), WebPush.privateKey(WebPush.unb64(priv)))

    @Test
    fun ejemploDelRfc8291() {
        // El ejemplo del apéndice A del RFC 8291.
        val plain = "When I grow up, I want to be a watermelon".toByteArray()
        val server = keyPair("yfWPiYE-n46HLnH0KqZOF1fJJU3MYrct3AELtAQ-oRw", "BP4z9KsN6nGRTbVYI_c7VJSPQTBtkgcy27mlmlMoZIIgDll6e3vCYLocInmYWAmS6TlzAC8wEqKK6PBru3jl7A8")
        val ua = keyPair("q1dXpw3UpT5VOmu_cf_v6ih07Aems3njxI-JWgLcM94", "BCVxsr7N_eNgVRqvHtD0zTZsEc6-VV-JvLexhqUzORcxaOzi6-AYWXvTBHm4bjyPjs7Vd8pZGH6SRpkNtoIAiw4")
        val auth = WebPush.unb64("BTBZMqHH6r4Tts7J_aSIgg")
        val salt = WebPush.unb64("DGv6ra1nlYgDCS1FRnbzlw")
        val out = WebPush.encrypt(plain, WebPush.rawPublic(ua.public as ECPublicKey), auth, server, salt)
        assertEquals("DGv6ra1nlYgDCS1FRnbzlwAAEABBBP4z9KsN6nGRTbVYI_c7VJSPQTBtkgcy27mlmlMoZIIgDll6e3vCYLocInmYWAmS6TlzAC8wEqKK6PBru3jl7A_yl95bQpu6cVPTpK4Mqgkf1CXztLVBSt2Ks3oZwbuwXPXLWyouBWLVWGNWQexSgSxsj_Qulcy4a-fN",
            WebPush.b64url(out))
        // Y el celular lo abre con su llave.
        assertEquals(String(plain), String(WebPush.decrypt(out, ua, auth)))
        // Con llaves nuevas (como en un envío de verdad) también.
        val ua2 = WebPush.newKeyPair()
        val msg = WebPush.encrypt("¡Va en camino! 🛵".toByteArray(), WebPush.rawPublic(ua2.public as ECPublicKey), auth)
        assertEquals("¡Va en camino! 🛵", String(WebPush.decrypt(msg, ua2, auth)))
    }

    @Test
    fun vapidYServiciosPermitidos() {
        val k = WebPush.newKeyPair()
        val jwt = WebPush.vapidJwt("https://fcm.googleapis.com", "https://api.ejemplo.com", 2_000_000_000, k.private as java.security.interfaces.ECPrivateKey)
        assertTrue(WebPush.verifyJwt(jwt, k.public as ECPublicKey))
        assertFalse(WebPush.verifyJwt(jwt, WebPush.newKeyPair().public as ECPublicKey))
        val claims = Json.parseToJsonElement(String(WebPush.unb64(jwt.split('.')[1]))).jsonObject
        assertEquals("https://fcm.googleapis.com", claims["aud"]!!.jsonPrimitive.content)
        assertEquals(2_000_000_000, claims["exp"]!!.jsonPrimitive.long)
        assertEquals(64, WebPush.unb64(jwt.split('.')[2]).size)
        assertEquals("https://updates.push.services.mozilla.com", WebPush.audience("https://updates.push.services.mozilla.com/wpush/v2/abc"))

        for (ok in listOf("https://fcm.googleapis.com/fcm/send/abc:123", "https://updates.push.services.mozilla.com/wpush/v2/x", "https://web.push.apple.com/QGx",
            "https://wns2-bl2p.notify.windows.com/w/?token=x"))
            assertTrue(WebPush.allowedEndpoint(ok), ok)
        for (bad in listOf("http://fcm.googleapis.com/fcm/send/abc", "https://127.0.0.1/x", "https://fcm.googleapis.com.evil.com/x", "https://evil.com/fcm.googleapis.com",
            "https://user@fcm.googleapis.com/x", "https://fcm.googleapis.com:8443/x", "https://notify.windows.com/x", "https://a.b.notify.windows.com/x", "nada", "https://fcm.googleapis.com"))
            assertFalse(WebPush.allowedEndpoint(bad), bad)
        assertFalse(WebPush.validPublic(ByteArray(65).also { it[0] = 4 }))
    }

    @Test
    fun textosDeLosAvisos() {
        fun l(id: Long, name: String, price: Long) = CartLine(id, name, "", 1.0, price, 0, true, null, true)
        val res = listOf(l(1, "Res para guisar", 26_000), l(2, "Arroz", 5_900))
        val n0 = AvisosPush.notice("Súper La Esquina", 58, DeliveryStatus.PREP, DeliveryStatus.OUT, "11:40 y 11:50", "", "", res, res, "RD$")!!
        assertEquals("Vitrina Pedidos · Súper La Esquina", n0.title)
        assertEquals("🛵 Tu pedido #58 va en camino. Llega entre 11:40 y 11:50.", n0.body)
        val swap = AvisosPush.notice("Súper", 58, DeliveryStatus.PREP, DeliveryStatus.PREP, null, "", "", res, listOf(l(3, "Res de primera", 26_000), l(2, "Arroz", 5_900)), "RD$")!!
        assertEquals("⚠️ No había Res para guisar: te pusimos Res de primera (mismo precio).", swap.body)
        assertEquals(AvisosPush.FALTA, swap.kind)
        assertEquals("⚠️ No había Res para guisar: lo quitamos de tu pedido #58.",
            AvisosPush.notice("Súper", 58, DeliveryStatus.PREP, DeliveryStatus.PREP, null, "", "", res, listOf(l(2, "Arroz", 5_900)), "RD$")!!.body)
        // Solo cambió la cantidad o se pesó: no se avisa.
        assertNull(AvisosPush.notice("Súper", 58, DeliveryStatus.PREP, DeliveryStatus.PREP, null, "", "", res, res.map { it.copy(qty = 2.0) }, "RD$"))
        assertEquals("❌ Súper no pudo tomar tu pedido #58: Estamos cerrando.",
            AvisosPush.notice("Súper", 58, DeliveryStatus.NEW, DeliveryStatus.VOID, null, "Estamos cerrando", "", res, res, "RD$")!!.body)
        assertTrue(AvisosPush.notice("Súper", 58, DeliveryStatus.OUT, DeliveryStatus.DONE, null, "", "", res, res, "RD$")!!.final)
    }

    // ---------- Con el servidor ----------

    private val baseUrl = System.getenv("TEST_DATABASE_URL")!!
    private var dbName: String? = null
    private lateinit var server: VitrinaServer

    private fun start() {
        dbName = "vt_" + Secure.digits(10)
        DriverManager.getConnection(baseUrl).use { it.createStatement().execute("CREATE DATABASE $dbName") }
        val url = baseUrl.replace(Regex("/[A-Za-z0-9_]+\\?"), "/$dbName?")
        val cfg = Config(url, Files.createTempDirectory("negocios").toFile(), Secure.bytes(32), Secure.bytes(32), "admin-" + Secure.token(16))
        server = VitrinaServer(cfg, ControlStore(url), Tenants(cfg.dataDir, cfg.masterKey), LogMailer())
    }

    @BeforeTest fun setUp() { dbName = null }

    @AfterTest
    fun tearDown() {
        val n = dbName ?: return
        server.tenants.close(); server.control.close()
        DriverManager.getConnection(baseUrl).use { it.createStatement().execute("DROP DATABASE IF EXISTS $n") }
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

    private suspend fun HttpClient.business(): Session {
        val c: DeviceCredentials = postJson("/v1/cuentas", SignupRequest("super@esquina.com", "Mostrador2026", "Bladimir", "Súper La Esquina", "SUPER", "1234", "Caja 1", "Android")).body()
        val t: TokenResponse = postJson("/v1/sesion/ficha", TokenRequest(c.deviceId, c.deviceSecret)).body()
        val admin = server.tenants.repo(c.businessId).db.appUserQueries.selectAll().executeAsList().single()
        val u: UserTokenResponse = postJson("/v1/sesion/usuario", UserLoginRequest(admin.id, "1234"), t.token).body()
        return Session(c.businessId, t.token, u.token)
    }

    private suspend fun HttpClient.op(s: Session, op: Op): HttpResponse = postJson("/v1/operaciones", OpRequest(Secure.token(8), op), s.token, s.user)

    /** Un celular de prueba: sus llaves y su dirección en el servicio de avisos de Google. */
    private class Phone(val name: String) {
        val keys: KeyPair = WebPush.newKeyPair()
        val auth: ByteArray = Secure.bytes(16)
        val endpoint = "https://fcm.googleapis.com/fcm/send/$name-" + Secure.token(8)
        fun req(slug: String = "", code: String = "") = PushSubReq(endpoint, WebPush.b64url(WebPush.rawPublic(keys.public as ECPublicKey)), WebPush.b64url(auth), slug, code)
    }

    private class Sent(val url: String, val headers: Map<String, String>, val body: ByteArray)

    private fun rows(endpoint: String): Int = server.control.txOwn { c -> c.q("SELECT COUNT(*) FROM push_suscripcion WHERE endpoint = ?", endpoint) { it.getInt(1) }.first() }

    @Test
    fun suscribirseYAvisosAlCambiarElPedido() = testApplication {
        start()
        val c = api()
        val s = c.business()
        fun id(r: HttpResponse) = kotlinx.coroutines.runBlocking { r.body<ApiResponse>().result.jsonPrimitive.long }
        fun p(n: String, price: Long, unit: String = "und") = ProductDraft(null, n, "", null, null, price / 2, price, 50.0, 0.0, unit, false, true, null, "")
        val arroz = id(c.op(s, Op.SaveProduct(p("Arroz Selecto 10 lb", 59_000), "Dueño")))
        val res = id(c.op(s, Op.SaveProduct(p("Res para guisar", 26_000), "Dueño")))
        val res2 = id(c.op(s, Op.SaveProduct(p("Res de primera", 26_000), "Dueño")))
        val cfg = ShopConfig(on = true, hours = List(7) { "00:00-24:00" })
        assertEquals(HttpStatusCode.OK, c.op(s, Op.SaveSettings(mapOf("bookingSlug" to "super-la-esquina", "shopConfig" to Shop.encode(cfg), "modDelivery" to "true",
            "deliveryZones" to Delivery.encodeZones(listOf(DeliveryZone("Los Mina", 10_000)))))).status)

        // El service worker servido trae los avisos (y abre el pedido al tocarlos).
        val sw = c.get("/sw-pedidos.js").bodyAsText()
        assertTrue("addEventListener('push'" in sw && "showNotification" in sw && "notificationclick" in sw, sw.takeLast(400))
        assertTrue("Avísame en este celular" in c.get("/tienda-app/app.js").bodyAsText())

        // La llave pública: la misma siempre (se crea una vez y se guarda cifrada).
        val key = c.get("/v1/avisos/llave").body<PushKey>().key
        assertEquals(65, WebPush.unb64(key).size)
        assertEquals(key, c.get("/v1/avisos/llave").body<PushKey>().key)
        val stored = server.control.txOwn { cn -> cn.q("SELECT valor FROM ajuste WHERE clave = ?", AvisosPush.KEY) { it.getString(1) }.single() }
        assertTrue(stored.startsWith("$key.")); assertFalse(WebPush.b64url(WebPush.rawPrivate(server.tienda.avisos.vapid.privateKey)) in stored)
        assertEquals(key, AvisosPush(server, server.tienda).vapid.publicB64)

        // El pedido (sin cuenta).
        val tok = server.tienda.token("super-la-esquina", System.currentTimeMillis() - 10_000)
        val placed: PubShopPlaced = c.postJson("/v1/tienda/super-la-esquina/pedido", PubShopOrderReq(listOf(ShopItemReq(arroz, 1.0), ShopItemReq(res, 2.0)), "Los Mina",
            "Laura Méndez", "809-555-0142", "Calle 5 #12", token = tok), ip = "10.0.0.4").body()
        val repo = server.tenants.repo(s.biz)
        val d = repo.db.deliveryQueries.byId(repo.shopOrderByCode(placed.code)!!.deliveryId).executeAsOne()

        val sent = Collections.synchronizedList(mutableListOf<Sent>())
        var answer = 201
        server.tienda.avisos.http = { url, h, body -> sent += Sent(url, h, body); answer }
        val phone = Phone("laura")

        // Suscribirse: solo servicios conocidos, llaves que sirvan y un pedido que exista (o la cuenta).
        assertEquals(HttpStatusCode.BadRequest, c.postJson("/v1/avisos/suscribir", phone.req("super-la-esquina", placed.code).copy(endpoint = "https://169.254.169.254/latest"), ip = "10.0.1.1").status)
        assertEquals(HttpStatusCode.BadRequest, c.postJson("/v1/avisos/suscribir", phone.req("super-la-esquina", placed.code).copy(p256dh = WebPush.b64url(ByteArray(65))), ip = "10.0.1.1").status)
        assertEquals(HttpStatusCode.NotFound, c.postJson("/v1/avisos/suscribir", phone.req("super-la-esquina", "ZZZZZZZZZZ"), ip = "10.0.1.1").status)
        assertEquals(HttpStatusCode.Unauthorized, c.postJson("/v1/avisos/suscribir", phone.req(), ip = "10.0.1.1").status)
        val on = c.postJson("/v1/avisos/suscribir", phone.req("super-la-esquina", placed.code), ip = "10.0.1.1")
        assertEquals(HttpStatusCode.OK, on.status, on.bodyAsText())
        assertTrue(on.body<PushState>().on); assertFalse(on.body<PushState>().account)
        assertEquals(1, rows(phone.endpoint))
        // Dos veces: la misma fila.
        c.postJson("/v1/avisos/suscribir", phone.req("super-la-esquina", placed.code), ip = "10.0.1.1")
        assertEquals(1, rows(phone.endpoint))

        // Lo aceptan: le llega "aceptó tu pedido" cifrado para su celular, con el JWT de VAPID y la llave del servidor.
        assertEquals(HttpStatusCode.OK, c.op(s, Op.AcceptShopOrder(d.id, "40-60")).status)
        server.tienda.avisos.drain()
        assertEquals(1, sent.size)
        val m = sent.single()
        assertEquals(phone.endpoint, m.url)
        assertEquals("aes128gcm", m.headers["Content-Encoding"]); assertEquals("high", m.headers["Urgency"]); assertEquals("p${placed.code}", m.headers["Topic"])
        val auth = m.headers["Authorization"]!!
        assertTrue(auth.startsWith("vapid t=") && auth.endsWith(", k=$key"), auth)
        val jwt = auth.removePrefix("vapid t=").substringBefore(',')
        assertTrue(WebPush.verifyJwt(jwt, WebPush.publicKey(WebPush.unb64(key))))
        val payload = Json.parseToJsonElement(String(WebPush.decrypt(m.body, phone.keys, phone.auth))).jsonObject
        assertEquals("Vitrina Pedidos · Súper La Esquina", payload["title"]!!.jsonPrimitive.content)
        assertTrue(payload["body"]!!.jsonPrimitive.content.startsWith("✅ Súper La Esquina aceptó tu pedido #${d.number}"), payload.toString())
        assertTrue(Regex("Llega entre \\d{1,2}:\\d{2} y \\d{1,2}:\\d{2}\\.").containsMatchIn(payload["body"]!!.jsonPrimitive.content), payload.toString())
        assertEquals("/pedidos/t/super-la-esquina/p/${placed.code}", payload["url"]!!.jsonPrimitive.content)
        assertEquals("pedido-${placed.code}", payload["tag"]!!.jsonPrimitive.content)
        assertNotNull(server.control.txOwn { cn -> cn.q("SELECT ultimo_ok FROM push_suscripcion WHERE endpoint = ?", phone.endpoint) { it.getTimestamp(1) }.single() })

        // No había la res: le pusieron otra del mismo precio (aviso aparte).
        val lines = d.lines().map { if (it.productId == res) it.copy(productId = res2, name = "Res de primera") else it }
        val now = repo.db.deliveryQueries.byId(d.id).executeAsOne()
        assertEquals(HttpStatusCode.OK, c.op(s, Op.SaveDelivery(d.id, now.uid, null, now.clientName, now.phone, now.address, now.reference, now.mapLink, now.zone, lines,
            com.vitrinapos.data.Delivery.parseWeigh(now.weigh).toList(), now.fee, now.pay, now.changeFor, origin = now.origin)).status)
        server.tienda.avisos.drain()
        assertEquals(2, sent.size)
        val p2 = Json.parseToJsonElement(String(WebPush.decrypt(sent[1].body, phone.keys, phone.auth))).jsonObject
        assertEquals("⚠️ No había Res para guisar: te pusimos Res de primera (mismo precio).", p2["body"]!!.jsonPrimitive.content)
        assertEquals("pedido-${placed.code}-falta", p2["tag"]!!.jsonPrimitive.content)

        // Una operación repetida (mismo opId) no avisa dos veces; algo que no es del pedido tampoco.
        val junior = id(c.op(s, Op.SaveUser(null, "Junior Batista", "5678", Roles.COURIER, true)))
        val out = OpRequest(Secure.token(8), Op.MoveDelivery(d.id, DeliveryStatus.OUT, junior))
        assertEquals(HttpStatusCode.OK, c.postJson("/v1/operaciones", out, s.token, s.user).status)
        assertEquals(HttpStatusCode.OK, c.postJson("/v1/operaciones", out, s.token, s.user).status)
        server.tienda.avisos.drain()
        assertEquals(3, sent.size)
        assertTrue(String(WebPush.decrypt(sent[2].body, phone.keys, phone.auth)).contains("🛵 Tu pedido #${d.number} va en camino."))

        // El servicio contesta 500 cinco veces: se borra. 410 (ya no existe): se borra al momento.
        val other = Phone("otro")
        assertEquals(HttpStatusCode.OK, c.postJson("/v1/avisos/suscribir", other.req("super-la-esquina", placed.code), ip = "10.0.1.2").status)
        answer = 410
        repo.applyLocal(Op.DeliveryLocation(d.id, 18.48, -69.86, System.currentTimeMillis(), junior)) // no cambia nada para el cliente
        assertEquals(HttpStatusCode.OK, c.op(s, Op.ReturnDelivery(d.id, "No contestó")).status)
        server.tienda.avisos.drain()
        assertEquals(0, rows(phone.endpoint)); assertEquals(0, rows(other.endpoint))

        // 500: cuenta fallos y a los 5 se borra.
        val third = Phone("tercero")
        assertEquals(HttpStatusCode.OK, c.postJson("/v1/avisos/suscribir", third.req("super-la-esquina", placed.code), ip = "10.0.1.3").status)
        answer = 500
        repeat(4) { server.tienda.avisos.enqueue(AvisosPush.Job(s.biz, "super-la-esquina", placed.code, null, AvisosPush.Notice("t", "b", AvisosPush.ESTADO))) }
        server.tienda.avisos.drain()
        assertEquals(4, server.control.txOwn { cn -> cn.q("SELECT fallos FROM push_suscripcion WHERE endpoint = ?", third.endpoint) { it.getInt(1) }.single() })
        server.tienda.avisos.enqueue(AvisosPush.Job(s.biz, "super-la-esquina", placed.code, null, AvisosPush.Notice("t", "b", AvisosPush.ESTADO)))
        server.tienda.avisos.drain()
        assertEquals(0, rows(third.endpoint))

        // Quitarse con el interruptor.
        answer = 201
        val fourth = Phone("cuarto")
        assertEquals(HttpStatusCode.OK, c.postJson("/v1/avisos/suscribir", fourth.req("super-la-esquina", placed.code), ip = "10.0.1.4").status)
        val off = c.postJson("/v1/avisos/quitar", fourth.req("super-la-esquina", placed.code), ip = "10.0.1.4")
        assertEquals(HttpStatusCode.OK, off.status); assertFalse(off.body<PushState>().on)
        assertEquals(0, rows(fourth.endpoint))

        // Entregado: el último aviso y se borran los de ese pedido.
        assertEquals(HttpStatusCode.OK, c.postJson("/v1/avisos/suscribir", fourth.req("super-la-esquina", placed.code), ip = "10.0.1.4").status)
        assertEquals(HttpStatusCode.OK, c.op(s, Op.MoveDelivery(d.id, DeliveryStatus.NEW)).status)
        assertEquals(HttpStatusCode.OK, c.op(s, Op.MoveDelivery(d.id, DeliveryStatus.OUT, junior)).status)
        assertEquals(HttpStatusCode.OK, c.op(s, Op.ChargeDelivery(d.id, PaymentMethods.CASH, 200_000)).status)
        server.tienda.avisos.drain()
        val last = sent.last { it.url == fourth.endpoint }
        assertTrue(String(WebPush.decrypt(last.body, fourth.keys, fourth.auth)).contains("✅ Tu pedido #${d.number} se entregó"))
        assertEquals(0, rows(fourth.endpoint))

        // Muchos intentos seguidos desde el mismo lugar: se frena.
        val codes = (1..25).map { c.postJson("/v1/avisos/suscribir", Phone("x$it").req("super-la-esquina", placed.code), ip = "10.0.9.9").status }
        assertTrue(HttpStatusCode.TooManyRequests in codes)
    }

    @Test
    fun conCuentaTodosSusPedidosYAlSalirSeBorra() = testApplication {
        start()
        val c = api()
        val ses: CliSession = c.postJson("/v1/clientes/registro", CliRegisterReq("Laura Méndez", "809-555-0142", "laura@correo.com", "Mostrador2026"), ip = "10.2.0.1").body()
        val phone = Phone("cuenta")
        val r = c.postJson("/v1/avisos/suscribir", phone.req(), ses.token, ip = "10.2.0.1")
        assertEquals(HttpStatusCode.OK, r.status, r.bodyAsText())
        assertTrue(r.body<PushState>().account)
        assertEquals(1, rows(phone.endpoint))
        val sent = Collections.synchronizedList(mutableListOf<Sent>())
        server.tienda.avisos.http = { url, h, body -> sent += Sent(url, h, body); 201 }
        // Un pedido de su cuenta en cualquier negocio le avisa (aunque no lo haya encendido en ese pedido).
        server.tienda.avisos.enqueue(AvisosPush.Job(999, "otro", "ABCDEFGHJK", ses.me.id, AvisosPush.Notice("Vitrina Pedidos · Otro", "🛵 Va en camino", AvisosPush.ESTADO)))
        server.tienda.avisos.drain()
        assertEquals(1, sent.size)
        // Salir de la cuenta borra los avisos de la cuenta en ese celular.
        assertEquals(HttpStatusCode.OK, c.postJson("/v1/clientes/salir", mapOf("x" to "y"), ses.token, ip = "10.2.0.1").status)
        assertEquals(0, rows(phone.endpoint))
    }
}
