package com.vitrinapos.server

import com.vitrinapos.data.Op
import com.vitrinapos.data.Roles
import com.vitrinapos.net.DeviceCredentials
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
import java.nio.file.Files
import java.sql.DriverManager
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Mi plan decía "Solo el administrador maneja los equipos" al administrador cuando su sesión en la nube había vencido: sin la
 * sesión del usuario la nube no sabe quién es y ahora pide el PIN (401 con "PIN", que la app renueva sola con el PIN recordado).
 * Quien de verdad no tiene permiso sigue viendo "Solo el administrador…".
 */
class SesionUsuarioVencidaTest {
    private val baseUrl = System.getenv("TEST_DATABASE_URL")!!
    private lateinit var dbName: String
    private lateinit var server: VitrinaServer
    private val json = Json(Op.json) { explicitNulls = false }

    @BeforeTest
    fun setUp() {
        dbName = "vt_" + Secure.digits(10)
        DriverManager.getConnection(baseUrl).use { it.createStatement().execute("CREATE DATABASE $dbName") }
        val jdbc = baseUrl.replace(Regex("/[A-Za-z0-9_]+\\?"), "/$dbName?")
        val cfg = Config(jdbc, Files.createTempDirectory("sesion-vencida").toFile(), Secure.bytes(32), Secure.bytes(32), "admin-" + Secure.token(16))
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

    private suspend inline fun <reified T> HttpClient.postJson(path: String, body: T, token: String? = null): HttpResponse =
        post(path) { contentType(ContentType.Application.Json); setBody(body); token?.let { header("Authorization", "Bearer $it") } }

    @Test
    fun sinSesionDelUsuarioPidePinYSinPermisoDiceSoloElAdministrador() = testApplication {
        val c = api()
        val creds: DeviceCredentials = c.postJson("/v1/cuentas", SignupRequest("vencida@tienda.com", "Mostrador2026", "Daniela", "Spa Armonía", "SPA", "1234", "Caja 1", "Windows")).body()
        val t: TokenResponse = c.postJson("/v1/sesion/ficha", TokenRequest(creds.deviceId, creds.deviceSecret)).body()
        val repo = server.tenants.repo(creds.businessId)
        val admin = repo.db.appUserQueries.selectAll().executeAsList().single()
        runBlocking { repo.saveUser(null, "Ana Rosario", "5678", Roles.SELLER, true) }
        val seller = repo.db.appUserQueries.selectAll().executeAsList().first { it.role == Roles.SELLER }
        suspend fun devices(user: String?) = c.get("/v1/equipos") { header("Authorization", "Bearer ${t.token}"); user?.let { header("X-Usuario", it) } }

        // Sin la sesión del usuario (venció): pide el PIN, no "solo el administrador".
        val none = devices(null)
        assertEquals(HttpStatusCode.Unauthorized, none.status)
        assertTrue(none.bodyAsText().contains("PIN"), none.bodyAsText())
        // El administrador con su sesión: ve los equipos.
        val ua: UserTokenResponse = c.postJson("/v1/sesion/usuario", UserLoginRequest(admin.id, "1234"), t.token).body()
        assertEquals(HttpStatusCode.OK, devices(ua.token).status)
        // Una vendedora sin permiso de Usuarios: "Solo el administrador maneja los equipos".
        val us: UserTokenResponse = c.postJson("/v1/sesion/usuario", UserLoginRequest(seller.id, "5678"), t.token).body()
        val denied = devices(us.token)
        assertEquals(HttpStatusCode.Forbidden, denied.status)
        assertTrue(denied.bodyAsText().contains("Solo el administrador maneja los equipos"), denied.bodyAsText())
        // Pagar el plan (también es del administrador): lo mismo sin sesión.
        val bill = c.get("/v1/cobro") { header("Authorization", "Bearer ${t.token}") }
        assertEquals(HttpStatusCode.Unauthorized, bill.status)
    }
}
