package com.vitrinapos.server

import com.vitrinapos.data.ClientWas
import com.vitrinapos.data.EditMerge
import com.vitrinapos.data.Op
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.net.DeviceCredentials
import com.vitrinapos.net.LoginRequest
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
 * Dos equipos del mismo negocio cambiando el mismo producto o cliente en la nube: cada uno guarda solo lo que cambió;
 * si cambian el mismo dato queda el último y se anota en la actividad con el nombre del equipo.
 */
class DosEquiposMismaFichaNubeTest {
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
            header("X-Forwarded-For", "10.0.2.${(1..250).random()}")
            token?.let { header("Authorization", "Bearer $it") }
            user?.let { header("X-Usuario", it) }
        }

    @Test
    fun dosEquiposCambianLaMismaFicha() = testApplication {
        val c = api()
        val cred: DeviceCredentials = c.postJson("/v1/cuentas", SignupRequest("fichas@colmado.com", "Mostrador2026", "Juan", "Colmado La Esquina", "COLMADO", "1234", "Computadora", "Windows")).body()
        val t1: TokenResponse = c.postJson("/v1/sesion/ficha", TokenRequest(cred.deviceId, cred.deviceSecret)).body()
        val repo = server.tenants.repo(cred.businessId)
        val admin = repo.db.appUserQueries.selectAll().executeAsList().single()
        val u1: UserTokenResponse = c.postJson("/v1/sesion/usuario", UserLoginRequest(admin.id, "1234"), t1.token).body()
        // El celular: otro equipo del negocio.
        val cel: DeviceCredentials = c.postJson("/v1/sesion/equipo", LoginRequest("fichas@colmado.com", "Mostrador2026", "Celular")).body()
        val t2: TokenResponse = c.postJson("/v1/sesion/ficha", TokenRequest(cel.deviceId, cel.deviceSecret)).body()
        val u2: UserTokenResponse = c.postJson("/v1/sesion/usuario", UserLoginRequest(admin.id, "1234"), t2.token).body()
        suspend fun compu(o: Op) = c.postJson("/v1/operaciones", OpRequest(Secure.token(8), o), t1.token, u1.token).also { assertEquals(HttpStatusCode.OK, it.status, it.bodyAsText()) }
        suspend fun celular(o: Op) = c.postJson("/v1/operaciones", OpRequest(Secure.token(8), o), t2.token, u2.token).also { assertEquals(HttpStatusCode.OK, it.status, it.bodyAsText()) }

        val arroz = repo.applyLocal(Op.SaveProduct(ProductDraft(null, "Arroz La Garza 5 lb", "7460001200017", null, null, 16_500, 19_500, 42.0, 10.0, "und", true, true, null, ""), "Juan"), "Juan", "Computadora")
            .jsonPrimitive.content.toLong()
        fun now() = repo.db.productQueries.selectById(arroz).executeAsOne()
        fun abrir() = EditMerge.productNow(now(), repo.settings.value.taxRate)

        // Los dos abren la ficha; la computadora cambia el precio y el celular el mínimo.
        val w1 = abrir(); val w2 = abrir()
        compu(Op.SaveProduct(w1.copy(price = 21_000), "Juan", was = w1))
        celular(Op.SaveProduct(w2.copy(minStock = 4.0), "Juan", was = w2))
        assertEquals(21_000, now().price)
        assertEquals(4.0, now().minStock)
        assertEquals(42.0, now().stock)

        // Los dos cambian el precio: queda el último y se anota con el nombre del celular.
        val w3 = abrir(); val w4 = abrir()
        compu(Op.SaveProduct(w3.copy(price = 22_000), "Juan", was = w3))
        celular(Op.SaveProduct(w4.copy(price = 22_500), "Juan", was = w4))
        assertEquals(22_500, now().price)
        val clash = repo.db.auditQueries.between(0, Long.MAX_VALUE).executeAsList().single { it.action == EditMerge.AUDIT_TITLE }
        assertEquals("Celular", clash.device)
        assertTrue(clash.detail.startsWith("Arroz La Garza 5 lb (precio: "), clash.detail)
        assertTrue(clash.detail.contains("225.00 aquí") && clash.detail.contains("220.00 en otra caja"), clash.detail)

        // Clientes: la computadora pone el RNC, el celular el teléfono.
        val ana = repo.applyLocal(Op.SaveClient(null, "Ana Pérez", "8095550101", "", "", "", ""), "Juan", "Computadora").jsonPrimitive.content.toLong()
        val cw = ClientWas.of(repo.db.clientQueries.selectById(ana).executeAsOne())
        compu(Op.SaveClient(ana, "Ana Pérez", "8095550101", "", "131000001", "", "", was = cw))
        celular(Op.SaveClient(ana, "Ana Pérez", "8295550202", "", "", "", "", was = cw))
        val cl = repo.db.clientQueries.selectById(ana).executeAsOne()
        assertEquals("131000001", cl.docId)
        assertEquals("8295550202", cl.phone)
    }
}
