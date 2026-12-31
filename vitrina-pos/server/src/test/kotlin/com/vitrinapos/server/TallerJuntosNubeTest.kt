package com.vitrinapos.server

import com.vitrinapos.data.CartLine
import com.vitrinapos.data.Op
import com.vitrinapos.data.RepairDraft
import com.vitrinapos.data.RepairHandoff
import com.vitrinapos.data.RepairStatus
import com.vitrinapos.data.PaymentMethods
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
import java.nio.file.Files
import java.sql.DriverManager
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Cobrar juntos varios equipos del mismo cliente (85) en la nube: la operación llega por la API, hace una sola venta y
 * entrega las dos órdenes; reenviada con el mismo identificador (se cortó la red) no se cobra dos veces.
 */
class TallerJuntosNubeTest {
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

    private class Session(val biz: Long, val device: String, val token: String, val user: String)

    private suspend fun HttpClient.business(email: String, name: String): Session {
        val c: DeviceCredentials = postJson("/v1/cuentas", SignupRequest(email, "Mostrador2026", "Bladimir", name, "PHONES", "1234", "Caja 1", "Windows")).body()
        val t: TokenResponse = postJson("/v1/sesion/ficha", TokenRequest(c.deviceId, c.deviceSecret)).body()
        val admin = server.tenants.repo(c.businessId).db.appUserQueries.selectAll().executeAsList().single()
        val u: UserTokenResponse = postJson("/v1/sesion/usuario", UserLoginRequest(admin.id, "1234"), t.token).body()
        return Session(c.businessId, c.deviceId, t.token, u.token)
    }

    private suspend fun HttpClient.op(s: Session, op: Op): HttpResponse = postJson("/v1/operaciones", OpRequest(Secure.token(8), op), s.token, s.user)
    private suspend fun HttpClient.id(s: Session, op: Op): Long = op(s, op).let { r ->
        assertEquals(HttpStatusCode.OK, r.status, r.bodyAsText()); r.body<ApiResponse>().result!!.jsonPrimitive.content.toLong()
    }

    @Test
    fun cobrarJuntosEnLaNube() = testApplication {
        val c = api()
        val s = c.business("taller@celulares.com", "Bladi Tech Celular")
        val repo = server.tenants.repo(s.biz)
        assertEquals(HttpStatusCode.OK, c.op(s, Op.SaveSettings(mapOf("modTaller" to "true", "requireCash" to "false", "taxRate" to "0"))).status)
        val a = c.id(s, Op.SaveRepair(RepairDraft(clientName = "Milicen Ramos", clientPhone = "809-555-0142", brand = "OUKITEL", model = "C61 Pro", problem = "Pantalla", estimate = 130_000), PaymentMethods.CASH, "", null, ""))
        val b = c.id(s, Op.SaveRepair(RepairDraft(clientName = "Milicen Ramos", clientPhone = "8095550142", brand = "Lenovo", model = "Tab K10", problem = "Pantalla", estimate = 230_000), PaymentMethods.CASH, "", null, ""))
        for (id in listOf(a, b)) assertEquals(HttpStatusCode.OK, c.op(s, Op.SetRepairStatus(id, RepairStatus.READY, "", "")).status)
        fun labor(p: Long) = listOf(CartLine(null, "Reparación", "", 1.0, p, 0, false, null, false))
        val op = Op.DeliverRepairs(listOf(RepairHandoff(a, labor(130_000), true), RepairHandoff(b, labor(230_000), true)), PaymentMethods.CASH, 400_000, "", "", null, "")
        val sales = repo.db.saleQueries.selectRecent(100).executeAsList().size
        val req = OpRequest("juntos-" + Secure.token(6), op)
        val r1 = c.postJson("/v1/operaciones", req, s.token, s.user)
        assertEquals(HttpStatusCode.OK, r1.status, r1.bodyAsText())
        val saleId = r1.body<ApiResponse>().result!!.jsonPrimitive.content.toLong()
        assertEquals(sales + 1, repo.db.saleQueries.selectRecent(100).executeAsList().size)
        val sale = repo.db.saleQueries.selectById(saleId).executeAsOne()
        assertEquals(360_000, sale.total)
        assertEquals(40_000, sale.changeDue)
        // El usuario de la venta lo pone la nube.
        assertEquals("Bladimir", sale.userName)
        for (id in listOf(a, b)) repo.db.repairQueries.selectById(id).executeAsOne().let {
            assertEquals(RepairStatus.DELIVERED, it.status); assertEquals(saleId, it.saleId)
        }
        // Reenviada igual (no supo la respuesta): la misma venta, sin cobrar otra vez.
        val r2 = c.postJson("/v1/operaciones", req, s.token, s.user)
        assertEquals(HttpStatusCode.OK, r2.status, r2.bodyAsText())
        assertEquals(saleId, r2.body<ApiResponse>().result!!.jsonPrimitive.content.toLong())
        assertEquals(sales + 1, repo.db.saleQueries.selectRecent(100).executeAsList().size)
        // Otra vez con otro identificador: ya están entregadas.
        val r3 = c.op(s, op)
        assertTrue(r3.status != HttpStatusCode.OK, r3.bodyAsText())
        assertTrue(r3.bodyAsText().contains("ya fue entregada"), r3.bodyAsText())
    }
}
