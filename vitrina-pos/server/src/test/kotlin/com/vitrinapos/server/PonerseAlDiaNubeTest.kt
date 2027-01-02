package com.vitrinapos.server

import com.vitrinapos.data.Repository
import com.vitrinapos.data.Roles
import com.vitrinapos.data.Time
import com.vitrinapos.net.ApiResponse
import com.vitrinapos.net.CloudClient
import com.vitrinapos.net.DeviceCredentials
import com.vitrinapos.net.RowCodec
import com.vitrinapos.net.SchemaSync
import com.vitrinapos.net.SignupRequest
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import io.ktor.server.netty.NettyApplicationEngine
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.net.ServerSocket
import java.nio.file.Files
import java.sql.DriverManager
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Ponerse al día al actualizar, en la nube: `/v1/cambios?desde=0&tablas=…` da todas las filas de ahora de solo esas tablas,
 * por páginas, sin esperar y con el filtro del celular propio de un empleado; y un celular que guardó los cambios sin
 * conocer los fiados los recibe al ponerse al día, sin tocar su número de cambios.
 */
class PonerseAlDiaNubeTest {
    private val baseUrl = System.getenv("TEST_DATABASE_URL")!!
    private lateinit var dbName: String
    private lateinit var server: VitrinaServer
    private lateinit var engine: EmbeddedServer<NettyApplicationEngine, NettyApplicationEngine.Configuration>
    private lateinit var url: String
    private val clients = mutableListOf<Pair<Repository, CloudClient?>>()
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
        clients.forEach { (r, c) -> c?.stop(); runCatching { r.close() } }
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

    private fun changes(path: String, token: String): ApiResponse =
        json.decodeFromString(ApiResponse.serializer(), String(CloudClient.http(url, "GET", path, null, null, token, null, 40_000)))

    private fun count(r: Repository, table: String): Long =
        r.driver.executeQuery(null, "SELECT COUNT(*) FROM $table", { c -> app.cash.sqldelight.db.QueryResult.Value(if (c.next().value) c.getLong(0) ?: 0L else 0L) }, 0).value

    @Test
    fun soloLasTablasPedidasPorPaginasYElCelularSePoneAlDia(): Unit = runBlocking {
        val creds = CloudClient.signup(url, SignupRequest("jefe@celulares.com", "Mostrador2026", "Bladimir", "Bladi Tech Celular", "PHONES", "1234", "Compu", "Mac"))
        val (a, ca) = device(creds)
        ca.pull()
        val admin = a.db.appUserQueries.selectAll().executeAsList().single()
        a.currentUser.value = admin
        assertTrue(ca.loginUser(admin.id, "1234"))
        // 450 fiados en la nube.
        val cloud = server.tenants.repo(creds.businessId)
        cloud.db.transaction {
            for (i in 1..450) RowCodec.upsert(cloud.driver, "fiado", JsonObject(mapOf("id" to JsonPrimitive(i), "number" to JsonPrimitive(i),
                "clientName" to JsonPrimitive("Cliente $i"), "status" to JsonPrimitive("ACTIVE"), "createdAt" to JsonPrimitive(Time.now()))))
        }
        val tok = CloudClient.deviceToken(url, creds).token
        // Solo fiados, todos los de ahora, por páginas de 400.
        val p1 = changes("/v1/cambios?desde=0&tablas=fiado", tok)
        assertTrue(p1.more)
        assertEquals(400, p1.changes.size)
        assertTrue(p1.changes.all { it.t == "fiado" })
        val p2 = changes("/v1/cambios?desde=${p1.last}&tablas=fiado", tok)
        assertFalse(p2.more)
        assertTrue(p2.changes.all { it.t == "fiado" })
        assertEquals((1..450).map { it.toString() }.toSet(), (p1.changes + p2.changes).map { it.k }.toSet())
        // Varias tablas; y con tablas nunca se queda esperando.
        val two = changes("/v1/cambios?desde=0&tablas=appUser,fiado&reciente=1", tok)
        assertEquals(setOf("appUser", "fiado"), two.changes.map { it.t }.toSet())
        val t0 = System.currentTimeMillis()
        val none = changes("/v1/cambios?desde=${cloud.maxSeq() + 10}&tablas=fiado&esperar=1", tok)
        assertTrue(none.changes.isEmpty())
        assertTrue(System.currentTimeMillis() - t0 < 10_000, "no espera")

        // El celular propio de un empleado: con tablas también le llega sin lo privado de los demás.
        val ana = a.saveUser(null, "Ana Martínez", "5678", Roles.SELLER, true)
        ca.inviteMember(ana, "ana@gmail.com")
        val annaCreds = CloudClient.acceptInvite(url, com.vitrinapos.net.AcceptInviteRequest("ana@gmail.com", code("ana@gmail.com"), "Ana2026x", "Celular de Ana", "Android"))
        val anaTok = CloudClient.deviceToken(url, annaCreds).token
        val users = changes("/v1/cambios?desde=0&tablas=appUser", anaTok).changes
        assertTrue(users.all { it.t == "appUser" })
        val adminRow = users.single { it.row?.get("id")?.jsonPrimitive?.longOrNull == admin.id }.row!!
        assertEquals("", adminRow["pinHash"]!!.jsonPrimitive.content, "el PIN ajeno no llega")
        val anaRow = users.single { it.row?.get("id")?.jsonPrimitive?.longOrNull == ana }.row!!
        assertTrue(anaRow["pinHash"]!!.jsonPrimitive.content.isNotBlank(), "el suyo sí")

        // Su celular: copió todo con esta versión (queda anotado). Luego, como con la versión anterior, quedó sin los fiados.
        val (d, cd) = device(annaCreds)
        cd.pull()
        assertEquals(SchemaSync.current(), d.metaGet(SchemaSync.META))
        assertEquals(450L, count(d, "fiado"))
        d.driver.execute(null, "DELETE FROM fiado", 0)
        d.metaPut(SchemaSync.META, SchemaSync.current().split(';').filterNot { it.startsWith("fiado=") }.joinToString(";"))
        val seq = d.metaGet("lastSeq")
        // Al actualizar se pone al día: llegan los 450 y su número de cambios queda igual.
        assertEquals(450, cd.catchUpSchema())
        assertEquals(450L, count(d, "fiado"))
        assertEquals(seq, d.metaGet("lastSeq"))
        assertEquals(SchemaSync.current(), d.metaGet(SchemaSync.META))
        // Ya al día: no vuelve a pedir.
        assertEquals(0, cd.catchUpSchema())
    }
}
