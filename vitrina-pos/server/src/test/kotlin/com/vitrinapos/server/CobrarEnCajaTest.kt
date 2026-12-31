package com.vitrinapos.server

import com.vitrinapos.data.CartLine
import com.vitrinapos.data.CustomerTv
import com.vitrinapos.data.FiscalChoice
import com.vitrinapos.data.Op
import com.vitrinapos.data.OrderStatus
import com.vitrinapos.data.Orders
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.Repository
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
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.nio.file.Files
import java.sql.DriverManager
import java.util.UUID
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Vender y cobrar en caja en la nube: el pedido por la API, la TV que llama "Pase a caja", el e-CF al cobrar y los pedidos que vencen. */
class CobrarEnCajaTest {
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

    private suspend inline fun <reified T> HttpClient.postJson(path: String, body: T, token: String? = null, user: String? = null): HttpResponse =
        post(path) {
            contentType(ContentType.Application.Json); setBody(body)
            header("X-Forwarded-For", "10.0.0.1")
            token?.let { header("Authorization", "Bearer $it") }
            user?.let { header("X-Usuario", it) }
        }

    private class Session(val biz: Long, val token: String, val user: String)

    private suspend fun HttpClient.business(email: String, name: String): Session {
        val c: DeviceCredentials = postJson("/v1/cuentas", SignupRequest(email, "Mostrador2026", "Bladimir", name, "HARDWARE", "1234", "Caja 1", "Windows")).body()
        val t: TokenResponse = postJson("/v1/sesion/ficha", TokenRequest(c.deviceId, c.deviceSecret)).body()
        val admin = server.tenants.repo(c.businessId).db.appUserQueries.selectAll().executeAsList().single()
        val u: UserTokenResponse = postJson("/v1/sesion/usuario", UserLoginRequest(admin.id, "1234"), t.token).body()
        return Session(c.businessId, t.token, u.token)
    }

    private suspend fun HttpClient.op(s: Session, op: Op): HttpResponse = postJson("/v1/operaciones", OpRequest(Secure.token(8), op), s.token, s.user)

    private fun product(repo: Repository, name: String, price: Long, stock: Double = 10.0): Long =
        repo.applyLocal(Op.SaveProduct(ProductDraft(null, name, "", null, null, price / 2, price, stock, 1.0, "und", false, true, null, ""), "Dueño")).toString().toLong()

    @Test
    fun pedidoPorLaNubeLlamadoEnLaTvYVencido() = testApplication {
        val c = api()
        val s = c.business("caja@ferreteria.com", "Ferretería Los Pinos")
        server.control.addExtraModule(s.biz, Modules.TV, 0)
        val repo = server.tenants.repo(s.biz)
        assertEquals(HttpStatusCode.OK, c.op(s, Op.SaveSettings(mapOf("ordersOn" to "true", "orderExpiry" to "30", "tvTemplate" to "4"))).status)
        val pid = product(repo, "Taladro DeWalt 20 V", 895_000)
        val line = CartLine.of(repo.db.productQueries.selectById(pid).executeAsOne(), 1.0)
        // El vendedor envía el pedido: la nube le da su número y queda a su nombre.
        val r = c.op(s, Op.CreateOrder(UUID.randomUUID().toString(), listOf(line), null, "Consumidor final", note = "Lleva factura con RNC", callName = "Juan Méndez"))
        assertEquals(HttpStatusCode.OK, r.status, r.bodyAsText())
        val id = r.body<ApiResponse>().result!!.jsonPrimitive.content.toLong()
        val o = repo.db.saleOrderQueries.byId(id).executeAsOne()
        assertEquals("P-0001", o.number)
        assertEquals("Bladimir", o.sellerName)
        assertEquals("Juan Méndez", o.callName, "el nombre para llamarlo se guarda en la nube")
        // La caja lo recibe con los cambios.
        val changes: ApiResponse = c.get("/v1/cambios?desde=0") { header("Authorization", "Bearer ${s.token}"); header("X-Usuario", s.user) }.body()
        assertTrue(changes.changes.any { it.t == "saleOrder" && it.row?.get("number")?.jsonPrimitive?.content == "P-0001" && it.row?.get("callName")?.jsonPrimitive?.content == "Juan Méndez" })

        // La TV: pide "vivo" aunque sea la pantalla completa; al llamar el pedido sale "Pase a caja".
        val key = c.postJson("/v1/tv/enlace", com.vitrinapos.server.TvLinkReq(false), s.token, s.user).body<CustomerTv.Link>().url.substringAfter("#").substringAfter('.')
        assertTrue(c.get("/v1/tv/${s.biz}/datos?k=$key").body<TvData>().calls)
        assertNull(c.get("/v1/tv/${s.biz}/vivo?k=$key").body<TvLiveOut>().call)
        assertEquals(HttpStatusCode.OK, c.op(s, Op.CallOrder(id, "Caja 1")).status)
        val call = c.get("/v1/tv/${s.biz}/vivo?k=$key").body<TvLiveOut>().call!!
        assertEquals("P-0001", call.number); assertEquals("Caja 1", call.station)
        // En la TV (la ve todo el local): primer nombre e inicial del apellido.
        assertEquals("Juan M.", call.name)
        // Pasados unos segundos ya no sale.
        assertNull(PantallaTv(server).callOf(repo, System.currentTimeMillis() + PantallaTv.CALL_MS + 1_000))
        // Con "Llamar el pedido en la TV" sale al enviarlo.
        assertEquals(HttpStatusCode.OK, c.op(s, Op.SaveSettings(mapOf("orderTvCall" to "true"))).status)
        // Otro Juan M. esperando: la TV lo distingue por el número grande.
        c.op(s, Op.CreateOrder(UUID.randomUUID().toString(), listOf(line), null, "", callName = "Juan Martínez"))
        val second = c.get("/v1/tv/${s.biz}/vivo?k=$key").body<TvLiveOut>().call!!
        assertEquals("P-0002", second.number)
        assertEquals("Juan M.", second.name)
        assertNotEquals(call.number, second.number)

        // Vencen solos: con la tarea de la nube (y al pedir cambios) se anulan y queda en la actividad.
        val later = System.currentTimeMillis() + 31 * 60_000L
        assertEquals(2, server.orderExpiry.sweepAll(later))
        assertEquals(OrderStatus.EXPIRED, repo.db.saleOrderQueries.byId(id).executeAsOne().status)
        assertTrue(repo.db.auditQueries.between(0, Long.MAX_VALUE).executeAsList().any { it.action == "Venció el pedido P-0001" })
        assertNull(PantallaTv(server).callOf(repo), "un pedido vencido no se llama")
        // Apagado el modo, la TV no pregunta por los llamados.
        assertEquals(HttpStatusCode.OK, c.op(s, Op.SaveSettings(mapOf("ordersOn" to "false"))).status)
        assertFalse(c.get("/v1/tv/${s.biz}/datos?k=$key").body<TvData>().calls)
    }

    private val pw = "clave-de-prueba".toCharArray()

    private fun p12(): ByteArray {
        val f = File(Files.createTempDirectory("c").toFile(), "c.p12")
        val keytool = File(System.getProperty("java.home"), "bin/keytool").path
        val p = ProcessBuilder(keytool, "-genkeypair", "-alias", "f", "-keyalg", "RSA", "-keysize", "2048", "-dname",
            "CN=MARIA PEREZ, SERIALNUMBER=00113918205, C=DO", "-validity", "365", "-storetype", "PKCS12",
            "-keystore", f.path, "-storepass", String(pw), "-keypass", String(pw)).redirectErrorStream(true).start()
        p.inputStream.readBytes(); check(p.waitFor() == 0)
        return f.readBytes()
    }

    @Test
    fun elPedidoSeFacturaConECfAlCobrarlo(): Unit = runBlocking {
        val r = Repository(ServerPlatform(Files.createTempDirectory("pedido-ecf").toFile(), Secure.bytes(32)))
        r.saveSettings(r.currentSettings().copy(fiscalEnabled = true, fiscalRnc = "101010632", fiscalName = "FERRETERIA LOS PINOS SRL",
            fiscalAddress = "Av. Principal #24", taxRate = 18.0, pricesIncludeTax = true).copy(ordersOn = true))
        r.fiscal.installCertificate(p12(), pw)
        val exp = System.currentTimeMillis() + 300L * 86_400_000L
        r.saveFiscalRange(31, 1, 100, exp)
        r.openCashSession(0)
        val pid = product(r, "Taladro DeWalt 20 V", 895_000)
        val line = CartLine.of(r.productById(pid)!!, 1.0)
        // El vendedor pide crédito fiscal (E31); la caja lo cobra con el RNC del cliente.
        val id = r.applyLocal(Op.CreateOrder(UUID.randomUUID().toString(), listOf(line), null, "Juan Méndez", "131000002", ecfType = 31, sellerName = "Luis")).jsonPrimitive.content.toLong()
        assertEquals(31L, r.orderById(id)!!.ecfType)
        val sale = r.recordSale(listOf(line), null, 0, PaymentMethods.CASH, 895_000, null,
            fiscal = FiscalChoice(31, "131000002", "JUAN MENDEZ"), orderId = id)
        val doc = r.db.fiscalQueries.docBySale(sale).executeAsList().single()
        assertEquals(31L, doc.type)
        assertTrue(doc.encf.startsWith("E31"))
        assertNull(DgiiSchemas.validate(doc.xml), "cumple el XSD")
        assertEquals("Luis", r.saleById(sale)!!.sellerName)
        assertEquals(OrderStatus.DELIVERED, r.orderById(id)!!.status)
        // El QR del pedido también sirve con e-CF (lleva el tipo pedido).
        assertEquals(31, Orders.fromQr(Orders.qr(r.orderById(id)!!)!!)!!.ecfType)
    }

    @Test
    fun anularLaVentaDelPedidoYCadaEquipoSeAnotaSolo() = testApplication {
        val c = api()
        val s = c.business("anular@ferreteria.com", "Ferretería Los Pinos")
        val repo = server.tenants.repo(s.biz)
        assertEquals(HttpStatusCode.OK, c.op(s, Op.SaveSettings(mapOf("ordersOn" to "true", "orderDispatch" to "true", "requireCash" to "false"))).status)
        val pid = product(repo, "Taladro DeWalt 20 V", 895_000)
        val line = CartLine.of(repo.db.productQueries.selectById(pid).executeAsOne(), 1.0)
        val id = c.op(s, Op.CreateOrder(UUID.randomUUID().toString(), listOf(line), null, "", callName = "Pedro")).body<ApiResponse>().result!!.jsonPrimitive.content.toLong()
        val r = c.op(s, Op.RecordSale(listOf(line), null, "", 0, PaymentMethods.CASH, 895_000, null, "caja", null, "", System.currentTimeMillis(), orderId = id))
        assertEquals(HttpStatusCode.OK, r.status, r.bodyAsText())
        val sale = r.body<ApiResponse>().result!!.jsonPrimitive.content.toLong()
        assertEquals(OrderStatus.PAID, repo.orderById(id)!!.status)
        // Se anula la venta: el pedido queda "Anulado (se anuló su venta)" con la fecha y quién, y sale de Por entregar.
        assertEquals(HttpStatusCode.OK, c.op(s, Op.VoidSale(sale, "otro", "Se equivocó de taladro")).status)
        val o = repo.orderById(id)!!
        assertEquals(OrderStatus.VOID, o.status)
        assertEquals("Anulado (se anuló su venta)", OrderStatus.label(o))
        assertEquals("Bladimir", o.voidedBy)
        assertTrue(o.voidedAt != null)
        assertTrue(repo.db.saleOrderQueries.toDeliver().executeAsList().isEmpty())
        // Los equipos lo reciben así con los cambios.
        val changes: ApiResponse = c.get("/v1/cambios?desde=0") { header("Authorization", "Bearer ${s.token}"); header("X-Usuario", s.user) }.body()
        assertTrue(changes.changes.any { it.t == "saleOrder" && it.row?.get("status")?.jsonPrimitive?.content == "VOID" && it.row?.get("voidedBy")?.jsonPrimitive?.content == "Bladimir" })
        assertEquals(1, repo.orderReport(0, Long.MAX_VALUE).saleVoided.size)

        // Un vendedor (sin permiso de Configuración) abre su celular: el equipo se anota solo, pero no puede cambiar la lista.
        val luis = c.op(s, Op.SaveUser(null, "Luis", com.vitrinapos.net.Crypto.pinHash("2468"), com.vitrinapos.data.Roles.SELLER, true)).body<ApiResponse>().result!!.jsonPrimitive.content.toLong()
        val lt: UserTokenResponse = c.postJson("/v1/sesion/usuario", UserLoginRequest(luis, "2468"), s.token).body()
        val seller = Session(s.biz, s.token, lt.token)
        val phone = com.vitrinapos.data.OrderStation("celular-luis", "Celular de Luis", "Celular", sells = true, charges = false)
        val reg = c.op(seller, Op.RegisterStation(phone))
        assertEquals(HttpStatusCode.OK, reg.status, reg.bodyAsText())
        assertEquals(listOf(phone), Orders.stations(repo.currentSettings()))
        assertEquals(HttpStatusCode.Forbidden, c.op(seller, Op.SaveSettings(mapOf("orderStations" to "[]"))).status)
        // Otra vez (o con otro papel) no cambia nada: el papel lo cambia quien tiene Configuración.
        assertEquals("false", c.op(seller, Op.RegisterStation(phone.copy(charges = true, name = "Otro"))).body<ApiResponse>().result!!.jsonPrimitive.content)
        assertEquals(listOf(phone), Orders.stations(repo.currentSettings()))
    }
}
