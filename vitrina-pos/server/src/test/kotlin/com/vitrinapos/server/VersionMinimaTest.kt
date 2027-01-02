package com.vitrinapos.server

import com.vitrinapos.AppInfo
import com.vitrinapos.data.CartLine
import com.vitrinapos.data.MinVersion
import com.vitrinapos.data.MustUpdateException
import com.vitrinapos.data.Op
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.Repository
import com.vitrinapos.net.ApiResponse
import com.vitrinapos.net.CloudClient
import com.vitrinapos.net.DeviceCredentials
import com.vitrinapos.net.ErrorBody
import com.vitrinapos.net.MinVersionInfo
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
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import io.ktor.server.netty.NettyApplicationEngine
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import java.net.ServerSocket
import java.nio.file.Files
import java.sql.DriverManager
import java.time.LocalDate
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Versión mínima obligatoria: el panel la pone, la nube frena a las versiones viejas y la cola no pierde ventas. */
class VersionMinimaTest {
    private val baseUrl = System.getenv("TEST_DATABASE_URL")!!
    private lateinit var dbName: String
    private lateinit var jdbc: String
    private lateinit var server: VitrinaServer
    private val adminToken = "admin-" + Secure.token(16)
    private val json = Json(Op.json) { explicitNulls = false }
    private val day = 86_400_000L

    @BeforeTest
    fun setUp() {
        dbName = "vt_" + Secure.digits(10)
        DriverManager.getConnection(baseUrl).use { it.createStatement().execute("CREATE DATABASE $dbName") }
        jdbc = baseUrl.replace(Regex("/[A-Za-z0-9_]+\\?"), "/$dbName?")
        val cfg = Config(jdbc, Files.createTempDirectory("versiones").toFile(), Secure.bytes(32), Secure.bytes(32), adminToken)
        server = VitrinaServer(cfg, ControlStore(jdbc), Tenants(cfg.dataDir, cfg.masterKey), LogMailer())
        server.latestPublished = { "1.80.0" }
    }

    @AfterTest
    fun tearDown() {
        server.tenants.close(); server.control.close()
        DriverManager.getConnection(baseUrl).use { it.createStatement().execute("DROP DATABASE IF EXISTS $dbName") }
    }

    // ---------- Comparación ----------

    @Test
    fun comparaVersiones() {
        assertTrue(MinVersion.compare("1.80.0", "1.9.0") > 0)
        assertTrue(MinVersion.compare("1.9.0", "1.80.0") < 0)
        assertTrue(MinVersion.compare("2.0.0", "1.99.99") > 0)
        assertEquals(0, MinVersion.compare("1.80.0", "1.80.0"))
        assertTrue(MinVersion.below("1.79.9", "1.80.0"))
        assertFalse(MinVersion.below("1.80.1", "1.80.0"))
        assertFalse(MinVersion.below("1.0.0", null))
        assertTrue(MinVersion.valid("1.80.0")); assertFalse(MinVersion.valid("1.80")); assertFalse(MinVersion.valid("uno.dos.tres"))
        assertEquals("1.78.0", MinVersion.fromUserAgent("VitrinaPOS/1.78.0"))
        assertNull(MinVersion.fromUserAgent("Mozilla/5.0"))
        val info = MinVersionInfo("1.80.0", 1_000L)
        assertEquals(MinVersion.Gate.WARN, MinVersion.gate(info, "1.79.0", 999L))
        assertEquals(MinVersion.Gate.BLOCKED, MinVersion.gate(info, "1.79.0", 1_000L))
        assertEquals(MinVersion.Gate.OK, MinVersion.gate(info, "1.80.0", 5_000L))
        assertEquals(MinVersion.Gate.OK, MinVersion.gate(null, "1.0.0"))
    }

    // ---------- La nube: antes y después de la fecha ----------

    private fun ApplicationTestBuilder.api(): HttpClient {
        application { vitrinaApi(server) }
        return createClient { install(ContentNegotiation) { json(json) } }
    }

    private suspend inline fun <reified T> HttpClient.postJson(path: String, body: T, token: String? = null, user: String? = null, agent: String? = null): HttpResponse =
        post(path) {
            contentType(ContentType.Application.Json); setBody(body)
            token?.let { header("Authorization", "Bearer $it") }
            user?.let { header("X-Usuario", it) }
            agent?.let { header("User-Agent", it) }
        }

    @Test
    fun antesYDespuesDeLaFecha() = testApplication {
        val c = api()
        val creds: DeviceCredentials = c.postJson("/v1/cuentas", SignupRequest("ver@tienda.com", "Mostrador2026", "Bladimir", "Mi Tienda", "PHONES", "1234", "Caja 1", "Android")).body()
        val t: TokenResponse = c.postJson("/v1/sesion/ficha", TokenRequest(creds.deviceId, creds.deviceSecret), agent = "VitrinaPOS/1.78.0").body()
        val admin = server.tenants.repo(creds.businessId).db.appUserQueries.selectAll().executeAsList().single()
        val ut: UserTokenResponse = c.postJson("/v1/sesion/usuario", UserLoginRequest(admin.id, "1234"), t.token).body()
        suspend fun op(o: Op, agent: String, opId: String = Secure.token(8)) = c.postJson("/v1/operaciones", OpRequest(opId, o), t.token, ut.token, agent)

        // Sin requisito, la app no recibe nada y todo pasa.
        assertNull(c.get("/v1/cambios?desde=0") { header("Authorization", "Bearer ${t.token}") }.body<ApiResponse>().required)
        // Antes de la fecha: se avisa, pero todo pasa.
        server.control.setMinVersion("1.80.0", System.currentTimeMillis() + 5 * day, "Arreglo del ITBIS en las notas de crédito.")
        assertEquals(HttpStatusCode.OK, op(Op.OpenCash(10000, "", ""), "VitrinaPOS/1.78.0").status)
        val req = c.get("/v1/cambios?desde=0") { header("Authorization", "Bearer ${t.token}") }.body<ApiResponse>().required
        assertNotNull(req)
        assertEquals("1.80.0", req.minVersion)
        assertEquals("Arreglo del ITBIS en las notas de crédito.", req.message)
        assertEquals("1.80.0", c.get("/v1/version-minima").body<MinVersionInfo>().minVersion)

        // Después de la fecha: una operación de la versión vieja no entra (426) y dice por qué.
        server.control.setMinVersion("1.80.0", System.currentTimeMillis() - 1_000, "")
        val pid = server.tenants.repo(creds.businessId).applyLocal(
            Op.SaveProduct(ProductDraft(null, "Cargador", "CRG-1", null, null, 30000, 85000, 9.0, 1.0, "und", true, true, null, ""), ""), "Dueño", "Caja 1").let { (it as kotlinx.serialization.json.JsonPrimitive).content.toLong() }
        val p = server.tenants.repo(creds.businessId).db.productQueries.selectById(pid).executeAsOne()
        fun sale(offline: Boolean, at: Long = System.currentTimeMillis()) =
            Op.RecordSale(listOf(CartLine.of(p, 1.0)), null, "Consumidor final", 0, PaymentMethods.CASH, 85000, null, creds.deviceId, admin.id, "Bladimir", at, offline = offline)
        val blocked = op(sale(offline = false), "VitrinaPOS/1.78.0")
        assertEquals(426, blocked.status.value)
        assertEquals("Esta versión (1.78.0) ya no puede cobrar ni guardar cambios. Actualiza la app para seguir.", blocked.body<ErrorBody>().error)
        assertEquals(426, op(Op.OpenCash(10000, "", ""), "VitrinaPOS/1.78.0").status.value)
        // Lo que viene de la cola sin internet entra igual (ya se cobró): venta y abono marcados, o hechos antes de la fecha.
        assertEquals(HttpStatusCode.OK, op(sale(offline = true), "VitrinaPOS/1.78.0").status)
        assertEquals(HttpStatusCode.OK, op(sale(offline = false, at = System.currentTimeMillis() - day), "VitrinaPOS/1.78.0").status)
        assertEquals(HttpStatusCode.OK, op(Op.CashMove("", com.vitrinapos.data.CashMoveType.IN, 5000, "Cambio", "", at = System.currentTimeMillis() - day), "VitrinaPOS/1.78.0").status)
        // La versión nueva (o una que no dice su versión) pasa.
        assertEquals(HttpStatusCode.OK, op(sale(offline = false), "VitrinaPOS/1.80.0").status)
        assertEquals(HttpStatusCode.OK, op(sale(offline = false), "VitrinaPOS/1.81.2").status)
        // Leer los cambios y entrar siguen funcionando con la versión vieja.
        assertEquals(HttpStatusCode.OK, c.get("/v1/cambios?desde=0") { header("Authorization", "Bearer ${t.token}"); header("User-Agent", "VitrinaPOS/1.78.0") }.status)
        assertEquals(HttpStatusCode.OK, c.postJson("/v1/sesion/ficha", TokenRequest(creds.deviceId, creds.deviceSecret), agent = "VitrinaPOS/1.78.0").status)
        assertEquals(4, server.tenants.repo(creds.businessId).db.saleQueries.selectRecent(10).executeAsList().size)
    }

    // ---------- Panel ----------

    @Test
    fun panelGuardaYCuentaEquiposPorVersion() = testApplication {
        val c = api()
        suspend fun admin(path: String, body: Any? = null): HttpResponse =
            if (body == null) c.get("/admin/v1$path") { header("Authorization", "Bearer $adminToken") }
            else c.post("/admin/v1$path") { header("Authorization", "Bearer $adminToken"); contentType(ContentType.Application.Json); setBody(body as MinVersionSave) }
        val today = LocalDate.now(RD_ZONE)
        // Sin clave no.
        assertEquals(HttpStatusCode.Unauthorized, c.get("/admin/v1/version-minima").status)
        // Validaciones: formato, que ya esté publicada y la fecha.
        assertEquals(HttpStatusCode.BadRequest, admin("/version-minima", MinVersionSave("1.80", today.plusDays(5).toString())).status)
        assertEquals(HttpStatusCode.UnprocessableEntity, admin("/version-minima", MinVersionSave("1.81.0", today.plusDays(5).toString())).status)
        assertEquals(HttpStatusCode.BadRequest, admin("/version-minima", MinVersionSave("1.80.0", today.minusDays(1).toString())).status)
        assertEquals(HttpStatusCode.BadRequest, admin("/version-minima", MinVersionSave("1.80.0", "")).status)
        // Guarda y se lee igual.
        val saved = admin("/version-minima", MinVersionSave("1.80.0", today.plusDays(12).toString(), "  Arreglo del ITBIS  ")).body<MinVersionAdmin>()
        assertEquals("1.80.0", saved.minVersion)
        assertEquals(today.plusDays(12).toString(), saved.deadlineDay)
        assertEquals("Arreglo del ITBIS", saved.message)
        assertEquals("1.80.0", saved.latest)
        assertEquals("", saved.warning)
        val read = admin("/version-minima").body<MinVersionAdmin>()
        assertEquals(saved.copy(warning = ""), read)
        assertEquals(today.plusDays(12).atStartOfDay(RD_ZONE).toInstant().toEpochMilli(), read.deadline)
        assertTrue(server.control.adminActivity().any { it.first == "Versión mínima" })
        // Si no se sabe cuál es la última publicada, se guarda con un aviso.
        server.latestPublished = { null }
        assertTrue(admin("/version-minima", MinVersionSave("1.80.0", today.plusDays(12).toString())).body<MinVersionAdmin>().warning.isNotBlank())
        server.latestPublished = { "1.80.0" }

        // Equipos por versión: cada equipo dice su versión al pedir su ficha.
        suspend fun device(email: String, biz: String, agent: String): DeviceCredentials {
            val d: DeviceCredentials = c.postJson("/v1/cuentas", SignupRequest(email, "Mostrador2026", "Ana", biz, "PHONES", "1234", "Caja 1", "Android")).body()
            assertEquals(HttpStatusCode.OK, c.postJson("/v1/sesion/ficha", TokenRequest(d.deviceId, d.deviceSecret), agent = agent).status)
            return d
        }
        device("a@a.com", "Colmado Ana", "VitrinaPOS/1.80.0")
        device("b@b.com", "Farmacia Luz", "VitrinaPOS/1.78.0")
        val v = admin("/versiones").body<VersionsView>()
        assertEquals("1.80.0", v.minVersion)
        assertEquals(listOf("1.80.0", "1.78.0"), v.groups.map { it.version })
        assertEquals(listOf(true, false), v.groups.map { it.upToDate })
        assertEquals("Farmacia Luz", v.groups[1].list.single().name)
        assertEquals(1, v.groups[1].devices)

        // Quitar el requisito.
        assertNull(admin("/version-minima", MinVersionSave(null)).body<MinVersionAdmin>().minVersion)
        assertNull(server.minVersionInfo())
        assertTrue(admin("/versiones").body<VersionsView>().groups.all { it.upToDate })
    }

    /** Los negocios sin nube preguntan la versión mínima a /v1/version-minima: sin sesión, liviana y se puede guardar un rato. */
    @Test
    fun versionMinimaPublicaParaLosNegociosSinNube() = testApplication {
        val c = api()
        // Sin requisito: responde vacío (la app trabaja normal).
        val none = c.get("/v1/version-minima")
        assertEquals(HttpStatusCode.OK, none.status)
        assertNull(none.body<MinVersionInfo>().minVersion)
        // Lo que pone el panel es lo que reciben, sin ninguna sesión ni clave.
        val today = LocalDate.now(RD_ZONE)
        val saved = c.post("/admin/v1/version-minima") {
            header("Authorization", "Bearer $adminToken"); contentType(ContentType.Application.Json)
            setBody(MinVersionSave("1.80.0", today.plusDays(7).toString(), "Arreglo del ITBIS"))
        }.body<MinVersionAdmin>()
        val r = c.get("/v1/version-minima") { header("User-Agent", "VitrinaPOS/1.43.0") }
        assertEquals(HttpStatusCode.OK, r.status)
        assertEquals("public, max-age=300", r.headers["Cache-Control"])
        val info = r.body<MinVersionInfo>()
        assertEquals("1.80.0", info.minVersion)
        assertEquals(saved.deadline, info.deadline)
        assertEquals("Arreglo del ITBIS", info.message)
        assertEquals("1.80.0", info.latest)
        assertEquals(MinVersion.Gate.WARN, MinVersion.gate(info, "1.43.0", System.currentTimeMillis()))
        // Lo mismo que lee la app con su propio cliente.
        assertEquals(info, server.minVersionInfo())
    }

    // ---------- La app de verdad (núcleo + CloudClient) ----------

    @Test
    fun laColaNoDeshaceLaVenta(): Unit = runBlocking {
        val port = ServerSocket(0).use { it.localPort }
        val engine: EmbeddedServer<NettyApplicationEngine, NettyApplicationEngine.Configuration> =
            embeddedServer(Netty, port = port, host = "127.0.0.1") { vitrinaApi(server) }.start(wait = false)
        val url = "http://127.0.0.1:$port"
        val repos = mutableListOf<Repository>()
        try {
            val creds = CloudClient.signup(url, SignupRequest("cola@tienda.com", "Mostrador2026", "Bladimir", "Colmado", "COLMADO", "1234", "Caja 1", "Android"))
            val dir = Files.createTempDirectory("equipo").toFile()
            Repository(ServerPlatform(dir, Secure.bytes(32))).apply { metaPut("deviceId", creds.deviceId); metaPut("role", "cloud"); close() }
            val a = Repository(ServerPlatform(dir, Secure.bytes(32))).also { repos += it }
            val ca = CloudClient(a, url, creds.deviceId, creds.deviceSecret)
            a.remote = ca
            ca.pull()
            val admin = a.db.appUserQueries.selectAll().executeAsList().single()
            a.currentUser.value = admin
            assertTrue(ca.loginUser(admin.id, "1234"))
            a.openCashSession(100000)
            val pid = a.saveProduct(ProductDraft(null, "Refresco", "REF-1", null, null, 3000, 5000, 20.0, 1.0, "und", true, true, null, ""))
            ca.pull()
            val cloud = server.tenants.repo(creds.businessId)

            // Esta versión (la de las pruebas) queda vieja: la nube pide una mayor desde ya.
            val newer = AppInfo.VERSION.split('.').let { "${it[0]}.${it[1].toInt() + 1}.0" }
            server.control.setMinVersion(newer, System.currentTimeMillis() - 1_000, "")
            ca.pull()
            assertEquals(newer, ca.required.value?.minVersion, "la app se entera del requisito con los cambios")
            assertEquals(newer, MinVersionInfo.serializer().let { s -> Json.decodeFromString(s, a.metaGet("cloud.minVersion")!!) }.minVersion, "y lo guarda en el equipo")

            // Cobrar en línea: no se cobra, el mensaje es claro y no queda nada en la cola.
            val p = a.db.productQueries.selectById(pid).executeAsOne()
            val online = runCatching { a.recordSale(listOf(CartLine.of(p, 1.0)), null, 0, PaymentMethods.CASH, 5000, null) }.exceptionOrNull()
            assertTrue(online is MustUpdateException, "$online")
            assertEquals(MinVersion.blockedText(), online.message)
            assertEquals(0L, a.db.syncQueries.outboxCount().executeAsOne())
            assertNotNull(ca.mustUpdate.value)

            // Una venta hecha sin internet (marcada) entra igual al volver la red.
            val offline = CloudClient(a, "http://127.0.0.1:1", creds.deviceId, creds.deviceSecret)
            a.remote = offline
            assertTrue(a.recordSale(listOf(CartLine.of(p, 1.0)), null, 0, PaymentMethods.CASH, 5000, null) < 0)
            a.remote = ca
            ca.flushOutbox()
            assertEquals(0L, a.db.syncQueries.outboxCount().executeAsOne())
            assertEquals(1, cloud.db.saleQueries.selectRecent(10).executeAsList().size)

            // Una venta en la cola que la nube no acepta por la versión (como la de una app que no la marca): se queda
            // en la cola tal cual. No se deshace ni se aparta, y no sale aviso de "no entró".
            a.remote = offline
            val pending = a.recordSale(listOf(CartLine.of(p, 2.0)), null, 0, PaymentMethods.CASH, 10000, null)
            assertTrue(pending < 0)
            a.driver.execute(null, "UPDATE outbox SET payload = replace(payload, '\"offline\":true', '\"offline\":false')", 0)
            a.remote = ca
            val err = runCatching { ca.flushOutbox() }.exceptionOrNull()
            assertTrue(err is com.vitrinapos.net.HttpStatusException && err.code == 426, "$err")
            assertEquals(1L, a.db.syncQueries.outboxCount().executeAsOne(), "sigue en la cola")
            assertNotNull(a.db.saleQueries.selectById(pending).executeAsOneOrNull(), "la venta sigue en el equipo")
            assertTrue(a.offlineNotices.value.isEmpty(), "no se avisó que no entró")
            assertEquals(1, cloud.db.saleQueries.selectRecent(10).executeAsList().size)

            // Al actualizar (aquí: se quita el requisito), la cola se envía sola y la venta llega.
            server.control.setMinVersion(null, null, "")
            ca.pull()
            assertNull(ca.required.value)
            ca.flushOutbox()
            assertEquals(0L, a.db.syncQueries.outboxCount().executeAsOne())
            assertEquals(2, cloud.db.saleQueries.selectRecent(10).executeAsList().size)
        } finally {
            repos.forEach { runCatching { it.close() } }
            engine.stop(100, 1000)
        }
    }
}
