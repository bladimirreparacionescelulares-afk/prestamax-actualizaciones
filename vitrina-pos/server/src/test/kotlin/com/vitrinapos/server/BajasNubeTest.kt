package com.vitrinapos.server

import com.vitrinapos.data.Repository
import com.vitrinapos.data.Roles
import com.vitrinapos.net.CloudClient
import com.vitrinapos.net.DeviceCredentials
import com.vitrinapos.net.HttpStatusException
import com.vitrinapos.net.LoginRequest
import com.vitrinapos.net.SignupRequest
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import io.ktor.server.netty.NettyApplicationEngine
import kotlinx.coroutines.runBlocking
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
 * Bajas en la nube (67): un empleado desactivado no entra con su PIN ni con su correo (en su celular ni en otro equipo) y
 * vuelve a entrar al reactivarlo; un usuario eliminado pierde su acceso con correo; el plan cuenta al reactivar.
 */
class BajasNubeTest {
    private val baseUrl = System.getenv("TEST_DATABASE_URL")!!
    private lateinit var dbName: String
    private lateinit var server: VitrinaServer
    private lateinit var engine: EmbeddedServer<NettyApplicationEngine, NettyApplicationEngine.Configuration>
    private lateinit var url: String
    private val clients = mutableListOf<Pair<Repository, CloudClient?>>()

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

    @Test
    fun empleadoDesactivadoNoEntraPorLaNube(): Unit = runBlocking {
        val creds = CloudClient.signup(url, SignupRequest("jefe@celulares.com", "Mostrador2026", "Bladimir", "Celulares Bladimir", "PHONES", "1234", "Caja 1", "Android"))
        val (a, ca) = device(creds)
        ca.pull()
        val admin = a.db.appUserQueries.selectAll().executeAsList().single()
        a.currentUser.value = admin
        assertTrue(ca.loginUser(admin.id, "1234"))
        val ana = a.saveUser(null, "Ana Martínez", "5678", Roles.SELLER, true)
        ca.inviteMember(ana, "ana@gmail.com")
        val annaCreds = CloudClient.acceptInvite(url, com.vitrinapos.net.AcceptInviteRequest("ana@gmail.com", code("ana@gmail.com"), "Ana2026x", "Celular de Ana", "Android"))
        val (d, cd) = device(annaCreds)
        cd.pull()
        assertTrue(cd.loginUser(ana, "5678"))
        // Nadie se desactiva a sí mismo por la nube (la nube pone quién lo hace).
        val self = runCatching { a.setUserActive(admin.id, false) }.exceptionOrNull()
        assertTrue(self != null && self.message!!.contains("ti mismo"), "$self")
        // El administrador la desactiva.
        a.setUserActive(ana, false)
        val cloud = server.tenants.repo(creds.businessId)
        assertEquals(0, cloud.db.appUserQueries.selectById(ana).executeAsOne().active)
        assertTrue(cloud.activity(0, Long.MAX_VALUE).any { it.action == "Desactivó un usuario" && it.userName == "Bladimir" })
        // Su celular deja de funcionar, su PIN no entra en ningún equipo y su correo ya no abre el negocio.
        val phone = runCatching { CloudClient(d, url, annaCreds.deviceId, annaCreds.deviceSecret).ensureDeviceToken() }.exceptionOrNull()
        assertTrue(phone is HttpStatusException && phone.code == 401, "$phone")
        assertFalse(ca.loginUser(ana, "5678"), "su PIN no entra en la caja")
        val login = runCatching { CloudClient.login(url, LoginRequest("ana@gmail.com", "Ana2026x", "Otro celular", "Android")) }.exceptionOrNull()
        assertTrue(login is HttpStatusException, "$login")
        assertTrue(CloudClient.businesses(url, "ana@gmail.com", "Ana2026x").isEmpty())
        // Su invitación sigue (no se perdió): al reactivarla, vuelve a entrar sin hacer nada.
        a.setUserActive(ana, true)
        CloudClient(d, url, annaCreds.deviceId, annaCreds.deviceSecret).ensureDeviceToken()
        assertTrue(ca.loginUser(ana, "5678"))
        assertEquals(listOf("Empleado"), CloudClient.businesses(url, "ana@gmail.com", "Ana2026x").map { it.role })
    }

    @Test
    fun usuarioEliminadoPierdeSuCorreoYElPlanCuentaAlReactivar(): Unit = runBlocking {
        val creds = CloudClient.signup(url, SignupRequest("jefe2@celulares.com", "Mostrador2026", "Bladimir", "Celulares Bladimir", "PHONES", "1234", "Caja 1", "Android"))
        val (a, ca) = device(creds)
        ca.pull()
        val admin = a.db.appUserQueries.selectAll().executeAsList().single()
        a.currentUser.value = admin
        assertTrue(ca.loginUser(admin.id, "1234"))
        // Pedro (creado por error) nunca hizo nada: se elimina, y su invitación con correo se quita.
        val pedro = a.saveUser(null, "Pedro Núñez", "2468", Roles.SELLER, true)
        ca.inviteMember(pedro, "pedro@gmail.com")
        assertEquals(1, ca.members().size)
        a.deleteUser(pedro)
        assertEquals(null, server.tenants.repo(creds.businessId).db.appUserQueries.selectById(pedro).executeAsOneOrNull())
        assertTrue(ca.members().isEmpty())
        // Plan con 2 usuarios: con dos activos no se reactiva un tercero.
        val ana = a.saveUser(null, "Ana Martínez", "5678", Roles.SELLER, true)
        a.setUserActive(ana, false)
        a.saveUser(null, "Luis Gómez", "1357", Roles.SELLER, true)
        server.control.setPlan(creds.businessId, "esencial")
        assertEquals(2, server.entitlements(creds.businessId).maxUsers)
        val e = runCatching { a.setUserActive(ana, true) }.exceptionOrNull()
        assertTrue(e is HttpStatusException && e.code == 403, "$e")
        assertEquals(0, server.tenants.repo(creds.businessId).db.appUserQueries.selectById(ana).executeAsOne().active)
    }
}
