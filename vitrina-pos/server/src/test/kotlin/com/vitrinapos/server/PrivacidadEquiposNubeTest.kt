package com.vitrinapos.server

import com.vitrinapos.data.Bonus
import com.vitrinapos.data.EmployeeDraft
import com.vitrinapos.data.EmployeePay
import com.vitrinapos.data.Hr
import com.vitrinapos.data.HrPrivacy
import com.vitrinapos.data.Repository
import com.vitrinapos.data.Roles
import com.vitrinapos.data.saveEmployee
import com.vitrinapos.net.AcceptInviteRequest
import com.vitrinapos.net.ApiResponse
import com.vitrinapos.net.CloudClient
import com.vitrinapos.net.DeviceCredentials
import com.vitrinapos.net.HrSync
import com.vitrinapos.net.SignupRequest
import com.vitrinapos.net.UserLoginRequest
import com.vitrinapos.net.UserTokenResponse
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import io.ktor.server.netty.NettyApplicationEngine
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.net.ServerSocket
import java.nio.file.Files
import java.sql.DriverManager
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Nómina y cédulas en los equipos compartidos: la nube manda salarios, cédulas y la nómina a la caja solo con la sesión de
 * alguien que puede verlos; sin ella (o con la de una cajera) llegan escondidos. El celular personal de un empleado sigue
 * con su propia regla. La caja, con la app, pide lo que le falta al entrar el administrador y lo esconde al salir.
 */
class PrivacidadEquiposNubeTest {
    private val baseUrl = System.getenv("TEST_DATABASE_URL")!!
    private lateinit var dbName: String
    private lateinit var server: VitrinaServer
    private lateinit var engine: EmbeddedServer<NettyApplicationEngine, NettyApplicationEngine.Configuration>
    private lateinit var url: String
    private val clients = mutableListOf<Pair<Repository, CloudClient>>()
    private val json = Json { ignoreUnknownKeys = true }

    @BeforeTest
    fun setUp() {
        dbName = "vt_" + Secure.digits(10)
        DriverManager.getConnection(baseUrl).use { it.createStatement().execute("CREATE DATABASE $dbName") }
        val jdbc = baseUrl.replace(Regex("/[A-Za-z0-9_]+\\?"), "/$dbName?")
        val cfg = Config(jdbc, Files.createTempDirectory("nube").toFile(), Secure.bytes(32), Secure.bytes(32), "admin-x")
        server = VitrinaServer(cfg, ControlStore(jdbc), Tenants(cfg.dataDir, cfg.masterKey), LogMailer())
        val port = ServerSocket(0).use { it.localPort }
        engine = embeddedServer(Netty, port = port, host = "127.0.0.1") { vitrinaApi(server) }.start(wait = false)
        url = "http://127.0.0.1:$port"
    }

    @AfterTest
    fun tearDown() {
        clients.forEach { (r, c) -> c.stop(); runCatching { r.close() } }
        engine.stop(100, 1000)
        server.tenants.close(); server.control.close()
        DriverManager.getConnection(baseUrl).use { it.createStatement().execute("DROP DATABASE IF EXISTS $dbName") }
    }

    private fun device(creds: DeviceCredentials): Pair<Repository, CloudClient> {
        val dir = Files.createTempDirectory("equipo").toFile()
        Repository(ServerPlatform(dir, Secure.bytes(32))).apply { metaPut("deviceId", creds.deviceId); metaPut("role", "cloud"); close() }
        val repo = Repository(ServerPlatform(dir, Secure.bytes(32)))
        val c = CloudClient(repo, url, creds.deviceId, creds.deviceSecret)
        repo.remote = c
        clients += repo to c
        return repo to c
    }

    private fun code(email: String) = Regex("código (\\d{6})").find((server.mailer as LogMailer).sent.last { it.first == email }.second)!!.groupValues[1]

    private fun changes(token: String, user: String? = null): ApiResponse =
        json.decodeFromString(ApiResponse.serializer(), String(CloudClient.http(url, "GET", "/v1/cambios?desde=0&reciente=1", null, null, token, user, 40_000)))

    private fun userToken(token: String, id: Long, pin: String): String =
        json.decodeFromString(UserTokenResponse.serializer(), String(CloudClient.http(url, "POST", "/v1/sesion/usuario",
            json.encodeToString(UserLoginRequest.serializer(), UserLoginRequest(id, pin)).toByteArray(), "application/json", token, null, 20_000))).token

    private fun ApiResponse.user(id: Long): JsonObject = changes.single { it.t == "appUser" && it.row?.get("id")?.jsonPrimitive?.longOrNull == id }.row!!
    private fun JsonObject.s(k: String) = this[k]!!.jsonPrimitive.content

    @Test
    fun laCajaRecibeSalariosSoloConLaSesionDeRecursosHumanos(): Unit = runBlocking {
        val creds = CloudClient.signup(url, SignupRequest("jefe@colmado.com", "Mostrador2026", "Bladimir", "Colmado Sánchez", "COLMADO", "1234", "Caja 1", "Windows"))
        val (a, ca) = device(creds)
        ca.pull()
        val admin = a.db.appUserQueries.selectAll().executeAsList().single()
        a.currentUser.value = admin
        assertTrue(ca.loginUser(admin.id, "1234"))
        val luisa = a.saveUser(null, "Luisa Cajera", "5678", Roles.CASHIER, true)
        val pedro = a.saveEmployee(EmployeeDraft(null, "Pedro Gómez Lara", "809-555-0145", "1996-03-14", "pedro@correo.com", "Delivery",
            pay = EmployeePay(1_800_000, 0.0, Bonus.FORTNIGHTLY, Hr.TRANSFER, "Banreservas", "9600123344410", "001-1234567-8", "01234567", "Popular", "Humano")))

        val tok = CloudClient.deviceToken(url, creds).token
        // Sin nadie en la caja: sin salario, cédula, cuenta ni correo; el PIN de todos sí (para entrar sin conexión).
        val none = changes(tok)
        assertEquals(HrPrivacy.NONE, none.privacy); assertTrue(none.redacted)
        assertEquals("0", none.user(pedro).s("salary")); assertEquals("", none.user(pedro).s("cedula")); assertEquals("", none.user(pedro).s("bankAccount"))
        assertEquals("", none.user(pedro).s("email")); assertEquals("809-555-0145", none.user(pedro).s("phone"))
        assertTrue(none.user(admin.id).s("pinHash").isNotBlank()); assertTrue(none.user(luisa).s("pinHash").isNotBlank())
        assertTrue(none.changes.none { it.t == "hrEvent" })
        // Con la sesión de la cajera: igual.
        val cashier = changes(tok, userToken(tok, luisa, "5678"))
        assertEquals(HrPrivacy.NONE, cashier.privacy)
        assertEquals("0", cashier.user(pedro).s("salary"))
        // Con la del administrador: completo.
        val full = changes(tok, userToken(tok, admin.id, "1234"))
        assertEquals(HrPrivacy.FULL, full.privacy); assertTrue(!full.redacted)
        assertEquals("1800000", full.user(pedro).s("salary")); assertEquals("001-1234567-8", full.user(pedro).s("cedula"))
        assertTrue(full.changes.any { it.t == "hrEvent" })

        // El celular personal de Luisa sigue con su regla (sin el PIN de los demás) y no recibe el nivel de los compartidos.
        ca.inviteMember(luisa, "luisa@gmail.com")
        val mine = CloudClient.acceptInvite(url, AcceptInviteRequest("luisa@gmail.com", code("luisa@gmail.com"), "Luisa2026x", "Celular de Luisa", "Android"))
        val member = changes(CloudClient.deviceToken(url, mine).token)
        assertNull(member.privacy)
        assertEquals("", member.user(admin.id).s("pinHash")); assertEquals("0", member.user(pedro).s("salary"))
        assertTrue(member.user(luisa).s("pinHash").isNotBlank())

        // La caja con la app: sin nadie, guarda todo escondido.
        val (b, cb) = device(creds)
        cb.pull()
        fun pedroB() = b.db.appUserQueries.selectById(pedro).executeAsOne()
        assertTrue(HrSync.active(b))
        assertEquals(0L, pedroB().salary); assertEquals("", pedroB().cedula)
        // Entrar con el PIN sin conexión sigue funcionando.
        val adminB = b.db.appUserQueries.selectById(admin.id).executeAsOne()
        assertTrue(b.checkPin(adminB, "1234"))
        // Entra el administrador: pide de nuevo lo de Recursos Humanos con su sesión.
        b.currentUser.value = adminB
        assertTrue(cb.loginUser(admin.id, "1234"))
        assertTrue(cb.catchUpHr() > 0)
        assertEquals(1_800_000L, pedroB().salary); assertEquals("001-1234567-8", pedroB().cedula); assertEquals("Banreservas", pedroB().bankName)
        assertEquals(HrPrivacy.FULL, HrSync.held(b))
        // Sale: se esconde de la caja.
        cb.logoutUser(); b.currentUser.value = null
        assertTrue(cb.hideHr() > 0)
        assertEquals(0L, pedroB().salary); assertEquals("", pedroB().cedula); assertEquals("", pedroB().bankName)
        assertTrue(b.checkPin(b.db.appUserQueries.selectById(admin.id).executeAsOne(), "1234"))
        // En la nube sigue completo.
        assertEquals(1_800_000L, server.tenants.repo(creds.businessId).db.appUserQueries.selectById(pedro).executeAsOne().salary)
    }
}
