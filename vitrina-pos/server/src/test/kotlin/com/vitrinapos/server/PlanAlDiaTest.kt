package com.vitrinapos.server

import com.vitrinapos.data.Repository
import com.vitrinapos.net.ApiResponse
import com.vitrinapos.net.BillingView
import com.vitrinapos.net.CloudClient
import com.vitrinapos.net.DeviceCredentials
import com.vitrinapos.net.SignupRequest
import com.vitrinapos.net.TokenRequest
import com.vitrinapos.net.TokenResponse
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import io.ktor.server.netty.NettyApplicationEngine
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import java.net.ServerSocket
import java.nio.file.Files
import java.sql.DriverManager
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * El plan se pone al día solo: el dueño pagó (el panel registró el pago o aprobó la transferencia) y el equipo, con la app
 * abierta, deja de decir "El plan venció" sin esperar a renovar su ficha. Los cambios de la nube traen el plan como está.
 */
class PlanAlDiaTest {
    private val baseUrl = System.getenv("TEST_DATABASE_URL")!!
    private lateinit var dbName: String
    private lateinit var dbUrl: String
    private lateinit var server: VitrinaServer
    private lateinit var engine: EmbeddedServer<NettyApplicationEngine, NettyApplicationEngine.Configuration>
    private lateinit var url: String
    private val admin = "admin-" + Secure.token(16)
    private val clients = mutableListOf<Pair<Repository, CloudClient>>()
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    @BeforeTest
    fun setUp() {
        dbName = "vt_" + Secure.digits(10)
        DriverManager.getConnection(baseUrl).use { it.createStatement().execute("CREATE DATABASE $dbName") }
        dbUrl = baseUrl.replace(Regex("/[A-Za-z0-9_]+\\?"), "/$dbName?")
        val cfg = Config(dbUrl, Files.createTempDirectory("nube").toFile(), Secure.bytes(32), Secure.bytes(32), admin)
        server = VitrinaServer(cfg, ControlStore(dbUrl), Tenants(cfg.dataDir, cfg.masterKey), LogMailer())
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

    /** Venció hace 20 días (y la prueba hace 30): sin días de gracia, solo consulta. */
    private fun expire(biz: Long) {
        DriverManager.getConnection(dbUrl).use {
            it.createStatement().execute("UPDATE suscripcion SET prueba_hasta = now() - interval '30 days', pagado_hasta = now() - interval '20 days' WHERE negocio_id = $biz")
        }
        server.control.forgetCache()
    }

    private fun http(method: String, path: String, body: String?, token: String, user: String? = null) =
        String(CloudClient.http(url, method, path, body?.toByteArray(), "application/json", token, user, 15_000))

    private var extra: () -> String = { "" }
    private suspend fun waitFor(what: String, ms: Long = 10_000, check: () -> Boolean) {
        runCatching { withTimeout(ms) { while (!check()) delay(50) } }
        assertTrue(check(), what + " · " + extra())
    }

    @Test
    fun losCambiosTraenElPlanNuevo(): Unit = runBlocking {
        val creds = CloudClient.signup(url, SignupRequest("plan@tienda.com", "Mostrador2026", "Bladimir", "Bladi Tech Celular", "PHONES", "1234", "Caja 1", "Windows"))
        val biz = creds.businessId
        expire(biz)
        val tok = json.decodeFromString(TokenResponse.serializer(), http("POST", "/v1/sesion/ficha", json.encodeToString(TokenRequest.serializer(), TokenRequest(creds.deviceId, creds.deviceSecret)), ""))
        val before = json.decodeFromString(ApiResponse.serializer(), http("GET", "/v1/cambios?desde=0", null, tok.token))
        assertEquals("READ_ONLY", before.entitlements?.state, "los cambios traen el plan como está")

        // El panel registra 1 año pagado: la misma ficha (sin renovar) ya ve el plan al día en la próxima consulta.
        val until = System.currentTimeMillis() + 365L * 86_400_000L
        http("POST", "/admin/v1/negocios/$biz/pagado", """{"until":$until,"months":12,"amount":3490000}""", admin)
        val after = json.decodeFromString(ApiResponse.serializer(), http("GET", "/v1/cambios?desde=${before.last}", null, tok.token))
        assertEquals("ACTIVE", after.entitlements?.state)
        assertEquals(until, after.entitlements?.until)
        // Queda anotado como pago aprobado de 12 meses: Mi plan dice "pagado por 1 año".
        val owner = server.tenants.repo(biz).db.appUserQueries.selectAll().executeAsList().single()
        val user = json.decodeFromString(com.vitrinapos.net.UserTokenResponse.serializer(),
            http("POST", "/v1/sesion/usuario", json.encodeToString(com.vitrinapos.net.UserLoginRequest.serializer(), com.vitrinapos.net.UserLoginRequest(owner.id, "1234")), tok.token)).token
        val view = json.decodeFromString(BillingView.serializer(), http("GET", "/v1/cobro", null, tok.token, user))
        val last = view.payments.first()
        assertEquals(listOf(12, 3490000L, "manual", "aprobado"), listOf(last.months, last.amount, last.method, last.state))
        assertEquals("ACTIVE", view.entitlements?.state)

        // Una consulta que espera cambios (esperar=1) responde enseguida cuando cambia el plan, no a los 25 s.
        expire(biz)
        val waiting = async(kotlinx.coroutines.Dispatchers.IO) {
            val t0 = System.currentTimeMillis()
            val r = json.decodeFromString(ApiResponse.serializer(), http2("/v1/cambios?desde=${after.last}&esperar=1", tok.token))
            r to System.currentTimeMillis() - t0
        }
        delay(1_500)
        http("POST", "/admin/v1/negocios/$biz/pagado", """{"until":$until}""", admin)
        val (woke, took) = waiting.await()
        assertTrue(took < 10_000, "respondió al cambiar el plan ($took ms)")
        assertEquals("ACTIVE", woke.entitlements?.state)
        assertTrue(woke.planRev != after.planRev, "el número del plan subió")
        // Un equipo que pide esperar con un número viejo (el plan cambió justo antes de pedir) recibe el plan sin esperar.
        val t0 = System.currentTimeMillis()
        val stale = json.decodeFromString(ApiResponse.serializer(), http2("/v1/cambios?desde=${woke.last}&esperar=1&plan=${after.planRev}", tok.token))
        assertTrue(System.currentTimeMillis() - t0 < 5_000, "con un número viejo no espera")
        assertEquals(woke.planRev, stale.planRev)
    }

    private fun http2(path: String, token: String) = String(CloudClient.http(url, "GET", path, null, null, token, null, 35_000))

    @Test
    fun elEquipoAbiertoVePagoRecibido(): Unit = runBlocking {
        val creds = CloudClient.signup(url, SignupRequest("abierto@tienda.com", "Mostrador2026", "Bladimir", "Bladi Tech Celular", "PHONES", "1234", "Caja 1", "Windows"))
        val biz = creds.businessId
        expire(biz)
        val (r, c) = device(creds)
        c.start()
        extra = { "plan=${c.plan.value} estado=${c.status.value}" }
        waitFor("el equipo ve el plan vencido") { c.plan.value?.state == "READ_ONLY" }
        assertNull(c.paidNotice.value)

        // Se aprueba una transferencia de 1 año desde el panel, con la app abierta (sin cerrar ni renovar la ficha).
        val pid = server.control.addPayment(biz, server.entitlements(biz).plan, 12, 3490000, "transferencia", "4521", "")
        http("POST", "/admin/v1/cobros/$pid/aprobar", "", admin)
        waitFor("el plan pasa a al día solo", 8_000) { c.plan.value?.state == "ACTIVE" }
        // El aviso se pone un instante después del plan (primero se guarda el plan en el equipo).
        waitFor("sale el aviso verde", 3_000) { c.paidNotice.value != null }
        val notice = c.paidNotice.value
        assertNotNull(notice, "aviso verde de pago recibido")
        assertEquals(c.plan.value?.until, notice)
        // Mi plan: el último pago aprobado es el de 12 meses.
        waitFor("llegan los usuarios") { r.db.appUserQueries.selectAll().executeAsList().isNotEmpty() }
        val owner = r.db.appUserQueries.selectAll().executeAsList().single()
        r.currentUser.value = owner
        assertTrue(c.loginUser(owner.id, "1234"))
        val view = c.billing()
        assertEquals(12, view.payments.first { it.state == "aprobado" }.months)
        c.dismissPaidNotice()
        assertNull(c.paidNotice.value)
    }
}
