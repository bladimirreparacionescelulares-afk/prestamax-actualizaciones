package com.vitrinapos.server

import com.vitrinapos.data.CartLine
import com.vitrinapos.data.Loyalty
import com.vitrinapos.data.Op
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.RepairDraft
import com.vitrinapos.data.RepairStatus
import com.vitrinapos.data.SaleStatus
import com.vitrinapos.data.adjustPoints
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
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import java.nio.file.Files
import java.sql.DriverManager
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Menos cosas que piden internet (40), por /v1/operaciones: lo que se cobró sin internet con saldo a favor o puntos y la
 * entrega del taller llegan a la nube y no se rechazan aunque otro equipo ya haya gastado el saldo o entregado la orden.
 */
class MenosInternetApiTest {
    private val baseUrl = System.getenv("TEST_DATABASE_URL")!!
    private lateinit var dbName: String
    private lateinit var server: VitrinaServer
    private val json = Json(Op.json) { explicitNulls = false }

    @BeforeTest
    fun setUp() {
        dbName = "vt_" + Secure.digits(10)
        DriverManager.getConnection(baseUrl).use { it.createStatement().execute("CREATE DATABASE $dbName") }
        val jdbc = baseUrl.replace(Regex("/[A-Za-z0-9_]+\\?"), "/$dbName?")
        val cfg = Config(jdbc, Files.createTempDirectory("menos-internet").toFile(), Secure.bytes(32), Secure.bytes(32), "admin-" + Secure.token(16))
        server = VitrinaServer(cfg, ControlStore(jdbc), Tenants(cfg.dataDir, cfg.masterKey), LogMailer())
    }

    @AfterTest
    fun tearDown() {
        server.tenants.close(); server.control.close()
        DriverManager.getConnection(baseUrl).use { it.createStatement().execute("DROP DATABASE IF EXISTS $dbName") }
    }

    private fun ApplicationTestBuilder.api(): HttpClient {
        application { vitrinaApi(server) }
        return createClient { install(ContentNegotiation) { json(json) } }
    }

    private suspend inline fun <reified T> HttpClient.postJson(path: String, body: T, token: String? = null, user: String? = null): HttpResponse =
        post(path) {
            contentType(ContentType.Application.Json); setBody(body)
            token?.let { header("Authorization", "Bearer $it") }
            user?.let { header("X-Usuario", it) }
        }

    @Test
    fun saldoPuntosYTallerSinInternetEntranYQuedanPorRevisar() = testApplication {
        val c = api()
        val creds: DeviceCredentials = c.postJson("/v1/cuentas", SignupRequest("menos@tienda.com", "Mostrador2026", "Bladimir", "Mi Tienda", "PHONES", "1234", "Caja 1", "Android")).body()
        val t: TokenResponse = c.postJson("/v1/sesion/ficha", TokenRequest(creds.deviceId, creds.deviceSecret)).body()
        val repo = server.tenants.repo(creds.businessId)
        val admin = repo.db.appUserQueries.selectAll().executeAsList().single()
        val ut: UserTokenResponse = c.postJson("/v1/sesion/usuario", UserLoginRequest(admin.id, "1234"), t.token).body()
        suspend fun op(o: Op, opId: String = Secure.token(8)) = c.postJson("/v1/operaciones", OpRequest(opId, o), t.token, ut.token)
        fun id(e: kotlinx.serialization.json.JsonElement) = (e as JsonPrimitive).content.toLong()

        runBlocking { repo.updateSettings { it.copy(currencySymbol = "RD$", taxRate = 0.0) } }
        runBlocking { repo.updateSettings { it.copy(loyalty = Loyalty.encode(Loyalty.Config(on = true))) } }
        val pid = id(repo.applyLocal(Op.SaveProduct(ProductDraft(null, "Cargador", "CRG-1", null, null, 20_000, 45_000, 9.0, 1.0, "und", true, true, null, ""), ""), "Dueño", "Caja 1"))
        val p = repo.db.productQueries.selectById(pid).executeAsOne()
        val cid = id(repo.applyLocal(Op.SaveClient(null, "María Pérez", "", "", "", "", "")))
        repo.applyLocal(Op.GiveClientCredit(cid, 15_000, "Devolución"))
        runBlocking { repo.adjustPoints(cid, 300, "Bienvenida") }
        // Otra caja ya gastó RD$100 del saldo y 200 puntos.
        repo.applyLocal(Op.RemoveClientCredit(cid, 10_000, "Usado en otra caja"))
        runBlocking { repo.adjustPoints(cid, -200, "Usado en otra caja") }

        // La venta hecha sin internet con RD$150 de saldo y 300 puntos (RD$300) entra igual.
        val sale = Op.RecordSale(listOf(CartLine.of(p, 1.0)), cid, "María Pérez", 0, Loyalty.METHOD, 0, null, creds.deviceId, admin.id, "Bladimir",
            System.currentTimeMillis(), offline = true, creditPay = 15_000, pointsUsed = 300, pointsPay = 30_000)
        assertEquals(HttpStatusCode.OK, op(sale).status)
        val saved = repo.db.saleQueries.selectRecent(10).executeAsList().single()
        assertEquals(15_000, saved.creditPaid)
        assertEquals(0, repo.db.clientCreditQueries.balanceOf(cid).executeAsOne())
        assertTrue(repo.db.pointMoveQueries.balanceOf(cid).executeAsOne() >= 0)
        val audits = repo.db.auditQueries.between(0, Long.MAX_VALUE).executeAsList()
        assertTrue(audits.any { it.action == "Saldo a favor por revisar" && it.detail.contains("RD$100.00 por revisar") }, audits.joinToString { it.detail })
        assertTrue(audits.any { it.action == "Puntos por revisar" && it.detail.contains("200 puntos") }, audits.joinToString { it.detail })
        // En línea (sin la marca) sí se rechaza: no hay saldo.
        val online = sale.copy(offline = false, pointsUsed = 0, pointsPay = 0, paymentMethod = PaymentMethods.SALDO, creditPay = 45_000)
        assertEquals(422, op(online).status.value)

        // Taller: entregada en otro equipo mientras este no tenía internet.
        repo.applyLocal(Op.OpenCash(0, creds.deviceId, "Bladimir"))
        val rid = runBlocking {
            repo.saveRepair(RepairDraft(clientId = cid, clientName = "María Pérez", clientPhone = "809-555-0142", brand = "OUKITEL", model = "C61", problem = "Pantalla", estimate = 50_000))
        }
        runBlocking { repo.setRepairStatus(rid, RepairStatus.READY) }
        val labor = CartLine(null, "Reparación OUKITEL", "", 1.0, 50_000, 0, true, null, false)
        repo.applyLocal(Op.DeliverRepair(rid, listOf(labor), true, PaymentMethods.CASH, 50_000, "", creds.deviceId, admin.id, "Bladimir"))
        val stock = repo.db.productQueries.selectById(pid).executeAsOne().stock
        val deliver = Op.DeliverRepair(rid, listOf(labor, CartLine.of(p, 1.0)), true, PaymentMethods.CASH, 95_000, "", creds.deviceId, admin.id, "Bladimir",
            offline = true, at = System.currentTimeMillis() - 60_000)
        assertEquals(HttpStatusCode.OK, op(deliver).status)
        assertEquals(stock, repo.db.productQueries.selectById(pid).executeAsOne().stock, "no mueve el inventario otra vez")
        assertTrue(repo.db.auditQueries.between(0, Long.MAX_VALUE).executeAsList().any { it.action == "Entrega del taller para revisar" })
        assertEquals(3, repo.db.saleQueries.selectRecent(10).executeAsList().count { it.status == SaleStatus.OK })
        // La misma entrega reenviada (con el mismo identificador) no se cobra dos veces.
        val opId = Secure.token(8)
        val rid2 = runBlocking {
            repo.saveRepair(RepairDraft(clientId = cid, clientName = "María Pérez", clientPhone = "809-555-0142", brand = "Lenovo", model = "K10", problem = "Pantalla", estimate = 30_000))
        }
        val second = Op.DeliverRepair(rid2, listOf(labor.copy(price = 30_000)), true, PaymentMethods.CASH, 30_000, "", creds.deviceId, admin.id, "Bladimir", offline = true)
        assertEquals(HttpStatusCode.OK, op(second, opId).status)
        assertEquals(HttpStatusCode.OK, op(second, opId).status)
        assertEquals(RepairStatus.DELIVERED, repo.db.repairQueries.selectById(rid2).executeAsOne().status)
        assertEquals(4, repo.db.saleQueries.selectRecent(10).executeAsList().count { it.status == SaleStatus.OK })
    }
}
