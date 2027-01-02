package com.vitrinapos.server

import com.vitrinapos.data.Op
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.SheetChange
import com.vitrinapos.data.SheetValues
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
 * Editar en hoja en la nube: la misma regla que en el equipo. Cambiar existencias o mínimos pide el módulo inventario;
 * precios no. Lo que cambió en otra caja no se pisa (no se guarda nada), y la existencia queda como ajuste con su motivo.
 */
class EditarEnHojaNubeTest {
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
            header("X-Forwarded-For", "10.0.1.${(1..250).random()}")
            token?.let { header("Authorization", "Bearer $it") }
            user?.let { header("X-Usuario", it) }
        }

    @Test
    fun laNubeRevisaPlanConflictosYAjustes() = testApplication {
        val c = api()
        val cred: DeviceCredentials = c.postJson("/v1/cuentas", SignupRequest("hoja@colmado.com", "Mostrador2026", "Juan", "Colmado La Esquina", "COLMADO", "1234", "Caja 1", "Windows")).body()
        val t: TokenResponse = c.postJson("/v1/sesion/ficha", TokenRequest(cred.deviceId, cred.deviceSecret)).body()
        val repo = server.tenants.repo(cred.businessId)
        val admin = repo.db.appUserQueries.selectAll().executeAsList().single()
        val u: UserTokenResponse = c.postJson("/v1/sesion/usuario", UserLoginRequest(admin.id, "1234"), t.token).body()
        suspend fun op(o: Op) = c.postJson("/v1/operaciones", OpRequest(Secure.token(8), o), t.token, u.token)
        val arroz = repo.applyLocal(Op.SaveProduct(ProductDraft(null, "Arroz La Garza 5 lb", "7460001200017", null, null, 16_500, 19_500, 42.0, 10.0, "und", true, true, null, ""), "Juan"), "Juan", "Caja 1")
            .jsonPrimitive.content.toLong()

        // Un plan sin inventario: los precios sí, las existencias no (y no se guarda nada de esa hoja).
        server.control.createPlan("solo-ventas", "Solo ventas")
        server.control.setPlan(cred.businessId, "solo-ventas")
        val r1 = op(Op.EditProductsBatch(listOf(SheetChange(arroz, price = 20_500, stock = 40.0, was = SheetValues(price = 19_500, stock = 42.0))), "Conteo"))
        assertEquals(HttpStatusCode.Forbidden, r1.status, r1.bodyAsText())
        assertEquals(19_500, repo.db.productQueries.selectById(arroz).executeAsOne().price)
        val r2 = op(Op.EditProductsBatch(listOf(SheetChange(arroz, price = 20_500, was = SheetValues(price = 19_500)))))
        assertEquals(HttpStatusCode.OK, r2.status, r2.bodyAsText())
        assertEquals(20_500, repo.db.productQueries.selectById(arroz).executeAsOne().price)

        // Con inventario: la existencia queda como ajuste con el motivo de la hoja.
        server.control.setPlan(cred.businessId, "esencial")
        val r3 = op(Op.EditProductsBatch(listOf(SheetChange(arroz, stock = 40.0, was = SheetValues(stock = 42.0))), "Conteo"))
        assertEquals(HttpStatusCode.OK, r3.status, r3.bodyAsText())
        assertEquals(40.0, repo.db.productQueries.selectById(arroz).executeAsOne().stock)
        val move = repo.db.stockMoveQueries.kardex(arroz, 0, Long.MAX_VALUE).executeAsList().last()
        assertEquals("Conteo (hoja)", move.note)
        assertEquals("Juan", move.userName)

        // La hoja se cargó con 195 pero ya está en 205 (otra caja): no se pisa.
        val r4 = op(Op.EditProductsBatch(listOf(SheetChange(arroz, price = 21_000, was = SheetValues(price = 19_500)))))
        assertTrue(r4.status.value in 400..499, r4.bodyAsText())
        assertTrue(r4.bodyAsText().contains("otra caja"), r4.bodyAsText())
        assertEquals(20_500, repo.db.productQueries.selectById(arroz).executeAsOne().price)
    }
}
