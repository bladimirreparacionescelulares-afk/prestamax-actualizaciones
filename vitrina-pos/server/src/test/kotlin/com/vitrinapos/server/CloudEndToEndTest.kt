package com.vitrinapos.server

import com.vitrinapos.data.CartLine
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.Repository
import com.vitrinapos.net.CloudClient
import com.vitrinapos.net.DeviceCredentials
import com.vitrinapos.net.HttpStatusException
import com.vitrinapos.net.LoginRequest
import com.vitrinapos.net.OwnerLoginRequest
import com.vitrinapos.net.SignupRequest
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import io.ktor.server.netty.NettyApplicationEngine
import kotlinx.coroutines.delay
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.File
import java.net.ServerSocket
import java.nio.file.Files
import java.sql.DriverManager
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** La app (núcleo + CloudClient) contra el servidor de verdad, por HTTP, con dos equipos. */
class CloudEndToEndTest {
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

    /** Un equipo de la tienda: su propia carpeta y su base local, con el id que le dio la nube. */
    private fun device(creds: DeviceCredentials, base: String = url): Pair<Repository, CloudClient> {
        val dir = Files.createTempDirectory("equipo").toFile()
        Repository(ServerPlatform(dir, Secure.bytes(32))).apply { metaPut("deviceId", creds.deviceId); metaPut("role", "cloud"); close() }
        val repo = Repository(ServerPlatform(dir, Secure.bytes(32)))
        assertEquals(creds.deviceId, repo.deviceId)
        val c = CloudClient(repo, base, creds.deviceId, creds.deviceSecret)
        repo.remote = c
        clients += repo to c
        return repo to c
    }

    private suspend fun waitFor(what: String, check: () -> Boolean) {
        withTimeout(15_000) { while (!check()) delay(100) }.also { assertTrue(check(), what) }
    }

    @Test
    fun sucursalesEnLaNube(): Unit = runBlocking {
        val creds = CloudClient.signup(url, SignupRequest("suc@tienda.com", "Mostrador2026", "Bladimir", "Repuestos Sánchez", "PHONES", "1234", "Caja Principal", "Android"))
        val (a, ca) = device(creds)
        ca.pull()
        val admin = a.db.appUserQueries.selectAll().executeAsList().single()
        a.currentUser.value = admin
        assertTrue(ca.loginUser(admin.id, "1234"))
        a.openCashSession(100000)
        val pid = a.saveProduct(ProductDraft(null, "Cargador USB-C", "CRG-1", null, null, 30000, 85000, 10.0, 1.0, "und", true, true, null, ""))
        ca.pull()
        // Una sucursal nueva (plan Pro de prueba: sin límite).
        val norte = a.saveBranch(null, "Sucursal Norte", "Santiago", "")
        ca.pull()
        assertEquals(setOf("Principal", "Sucursal Norte"), a.branches.value.map { it.name }.toSet().ifEmpty { a.db.branchQueries.selectAll().executeAsList().map { it.name }.toSet() })
        // Un equipo nuevo entra eligiendo la sucursal Norte.
        assertEquals(listOf("Principal", "Sucursal Norte"), CloudClient.branches(url, "suc@tienda.com", "Mostrador2026", creds.businessId).map { it.name })
        val credsB = CloudClient.login(url, LoginRequest("suc@tienda.com", "Mostrador2026", "Caja Norte", "Windows", creds.businessId, norte))
        val (b, cb) = device(credsB)
        cb.pull()
        assertEquals(norte, b.branchId, "el equipo sabe en qué sucursal está")
        b.currentUser.value = b.db.appUserQueries.selectAll().executeAsList().single()
        assertTrue(cb.loginUser(admin.id, "1234"))
        b.openCashSession(50000)
        // En Norte no hay existencia todavía: no se puede vender lo que solo está en la Principal.
        val noStock = runCatching { b.recordSale(listOf(CartLine.of(b.productById(pid)!!, 1.0)), null, 0, PaymentMethods.CASH, 100000, null) }.exceptionOrNull()
        assertTrue(noStock?.message?.contains("sucursal") == true, "$noStock")
        b.registerEntry(listOf(com.vitrinapos.data.EntryLine(pid, 4.0, null)), null, "Pedido")
        b.recordSale(listOf(CartLine.of(b.productById(pid)!!, 1.0)), null, 0, PaymentMethods.CASH, 100000, null)
        val cloudRepo = server.tenants.repo(creds.businessId)
        assertEquals(mapOf(1L to 10.0, norte to 3.0), cloudRepo.stockByBranch(pid))
        cb.pull(); ca.pull()
        assertEquals(3.0, b.productById(pid)!!.stock)
        assertEquals(10.0, a.productById(pid)!!.stock, "la Principal no cambió")
        // Transferencia por la nube: la Principal envía 5 y la caja Norte los recibe.
        val t = a.sendTransfer(norte, listOf(com.vitrinapos.data.TransferLine(pid, 5.0)), "Pedido")
        assertEquals(mapOf(1L to 5.0, norte to 3.0), cloudRepo.stockByBranch(pid))
        cb.pull()
        val wrong = runCatching { a.receiveTransfer(t) }.exceptionOrNull()
        assertTrue(wrong?.message?.contains("Sucursal Norte") == true, "$wrong")
        b.receiveTransfer(t)
        assertEquals(mapOf(1L to 5.0, norte to 8.0), cloudRepo.stockByBranch(pid))
        cb.pull()
        assertEquals(8.0, b.productById(pid)!!.stock)
        assertTrue(cloudRepo.activity(0, Long.MAX_VALUE).any { it.action == "Recibió una transferencia" && it.device == "Caja Norte" })

        // El dueño mueve la caja Norte a la Principal: desde ahí vende de la Principal.
        ca.setDeviceBranch(credsB.deviceId, 1)
        assertTrue(ca.devices().first { it.id == credsB.deviceId }.branchId == 1L)
        // Plan Esencial: una sola sucursal.
        server.control.setPlan(creds.businessId, "esencial")
        val limit = runCatching { a.saveBranch(null, "Sucursal Este", "", "") }.exceptionOrNull()
        assertTrue(limit is HttpStatusException && limit.code == 403, "$limit")
    }

    @Test
    fun empleadoConSuPropioCorreo(): Unit = runBlocking {
        val creds = CloudClient.signup(url, SignupRequest("jefe@tienda.com", "Mostrador2026", "Bladimir", "Repuestos Sánchez", "PHONES", "1234", "Caja 1", "Android"))
        val (a, ca) = device(creds)
        ca.pull()
        val admin = a.db.appUserQueries.selectAll().executeAsList().single()
        a.currentUser.value = admin
        assertTrue(ca.loginUser(admin.id, "1234"))
        val ana = a.saveUser(null, "Ana", "5678", com.vitrinapos.data.Roles.SELLER, true)
        // El administrador invita a Ana: le llega un código por correo.
        ca.inviteMember(ana, "ana@gmail.com")
        val mail = (server.mailer as LogMailer).sent.last { it.first == "ana@gmail.com" }
        val code = Regex("código (\\d{6})").find(mail.second)!!.groupValues[1]
        assertEquals("INVITADO", ca.members().single().status)
        // Código equivocado: no entra.
        val bad = runCatching { CloudClient.acceptInvite(url, com.vitrinapos.net.AcceptInviteRequest("ana@gmail.com", "000000", "Ana2026x", "Celular de Ana")) }.exceptionOrNull()
        assertTrue(bad is HttpStatusException && bad.code == 400, "$bad")
        // Ana activa su acceso desde su celular: queda autorizado solo para ella.
        val annaCreds = CloudClient.acceptInvite(url, com.vitrinapos.net.AcceptInviteRequest("ana@gmail.com", code, "Ana2026x", "Celular de Ana", "Android"))
        assertEquals(ana, annaCreds.memberUserId)
        assertEquals("ACTIVO", ca.members().single().status)
        val (d, cd) = device(annaCreds)
        cd.pull()
        d.currentUser.value = d.db.appUserQueries.selectAll().executeAsList().first { it.id == ana }
        assertTrue(!cd.loginUser(admin.id, "1234"), "en su celular solo entra ella")
        val other = runCatching { CloudClient.http(url, "POST", "/v1/sesion/usuario", """{"userId":${admin.id},"pin":"1234"}""".toByteArray(), "application/json", cd.ensureDeviceToken(), null, 10_000) }.exceptionOrNull()
        assertTrue(other is HttpStatusException && other.code == 403, "$other")
        assertTrue(cd.loginUser(ana, "5678"))
        // Con su correo ve el negocio como empleada, pero no administra la cuenta.
        assertEquals(listOf("Empleado"), CloudClient.businesses(url, "ana@gmail.com", "Ana2026x").map { it.role })
        val owner = runCatching { CloudClient.ownerLogin(url, OwnerLoginRequest("ana@gmail.com", "Ana2026x")) }.exceptionOrNull()
        assertTrue(owner is HttpStatusException, "no es dueña: $owner")
        // Entra también en otra PC con su correo.
        val pc = CloudClient.login(url, LoginRequest("ana@gmail.com", "Ana2026x", "PC de Ana", "Windows"))
        assertEquals(ana, pc.memberUserId)
        // El administrador le quita el acceso: sus equipos dejan de funcionar.
        ca.revokeMember(ana)
        val cut = runCatching { CloudClient(d, url, annaCreds.deviceId, annaCreds.deviceSecret).ensureDeviceToken() }.exceptionOrNull()
        assertTrue(cut is HttpStatusException && cut.code == 401, "$cut")
        val again = runCatching { CloudClient.login(url, LoginRequest("ana@gmail.com", "Ana2026x", "Otro", "Android")) }.exceptionOrNull()
        assertTrue(again is HttpStatusException, "$again")
        assertTrue(server.tenants.repo(creds.businessId).activity(0, Long.MAX_VALUE).any { it.action == "Quitó el acceso con correo" })
    }

    @Test
    fun panelAdministrativo(): Unit = runBlocking {
        // La página del panel se sirve con sus protecciones.
        val page = java.net.URL("$url/panel").openConnection() as java.net.HttpURLConnection
        assertEquals(200, page.responseCode)
        assertTrue(page.getHeaderField("Content-Security-Policy").contains("frame-ancestors 'none'"))
        assertTrue(page.inputStream.readBytes().decodeToString().contains("Panel Vitrina"))
        assertEquals(200, (java.net.URL("$url/panel/app.js").openConnection() as java.net.HttpURLConnection).responseCode)
        assertEquals(404, (java.net.URL("$url/panel/otro.js").openConnection() as java.net.HttpURLConnection).responseCode)
        // Clave equivocada: no entra (y al rato frena).
        val bad = runCatching { CloudClient.http(url, "GET", "/admin/v1/negocios", null, null, "otra-clave", null, 10_000) }.exceptionOrNull()
        assertTrue(bad is HttpStatusException && bad.code == 401)
        fun admin(method: String, path: String, body: String? = null) =
            String(CloudClient.http(url, method, "/admin/v1$path", body?.toByteArray(), "application/json", "admin-x", null, 10_000))
        val creds = CloudClient.signup(url, SignupRequest("panel@tienda.com", "Mostrador2026", "Bladimir", "Tienda Panel", "COLMADO", "1234", "Caja", "Android"))
        val (a, ca) = device(creds)
        ca.pull()
        a.currentUser.value = a.db.appUserQueries.selectAll().executeAsList().single()
        assertTrue(ca.loginUser(a.currentUser.value!!.id, "1234"))
        a.openCashSession(0)
        val pid = a.saveProduct(ProductDraft(null, "Refresco", "R-1", null, null, 3000, 5000, 10.0, 1.0, "und", true, true, null, ""))
        a.recordSale(listOf(CartLine.of(a.productById(pid)!!, 2.0)), null, 0, PaymentMethods.CASH, 10000, null)
        // La lista del panel trae el tamaño y el uso de cada negocio.
        val list = Json.parseToJsonElement(admin("GET", "/negocios")).jsonArray.map { it.jsonObject }
        val row = list.first { it["name"]!!.jsonPrimitive.content == "Tienda Panel" }
        assertEquals(10000L, row["sales30"]!!.jsonPrimitive.long)
        assertEquals(1, row["users"]!!.jsonPrimitive.int)
        assertEquals("Bladimir", row["ownerName"]!!.jsonPrimitive.content)
        // Planes: precios, límites y módulos (por ejemplo, decidir si Taller va en Esencial).
        admin("POST", "/planes/esencial/precios", """{"monthly":99900,"yearly":999900}""")
        admin("POST", "/planes/esencial/limites", """{"maxDevices":2,"maxUsers":3,"maxBranches":1}""")
        admin("POST", "/planes/esencial/modulos", """{"module":"taller","include":true}""")
        val noSales = runCatching { admin("POST", "/planes/esencial/modulos", """{"module":"ventas","include":false}""") }.exceptionOrNull()
        assertTrue(noSales is HttpStatusException && noSales.code == 400)
        admin("POST", "/negocios/${creds.businessId}/plan", """{"plan":"esencial"}""")
        val ent = server.entitlements(creds.businessId)
        assertEquals(2, ent.maxDevices); assertEquals(3, ent.maxUsers)
        assertTrue("taller" in ent.modules)
        assertTrue(Json.parseToJsonElement(admin("GET", "/actividad")).jsonArray.size >= 4)
    }

    /**
     * 2.7f: un equipo nuevo baja solo los últimos 90 días (más lo que falta por cobrar); una venta vieja se trae al abrirla,
     * "Ver ventas anteriores" trae por partes, el equipo borra cada día lo que pasó de los 90 días y la nube compacta su registro.
     */
    @Test
    fun historialRecienteYVentasViejas(): Unit = runBlocking {
        val owner = CloudClient.signup(url, SignupRequest("historial@tienda.com", "Mostrador2026", "Ana", "Tienda Vieja", "COLMADO", "1234", "PC", "Windows"))
        val cloud = server.tenants.repo(owner.businessId)
        val day = 86_400_000L
        val now = System.currentTimeMillis()
        fun sale(n: Long, at: Long): Long {
            cloud.db.saleQueries.insert(n, null, "Consumidor final", 10_000, 0, 1_525, 10_000, 5_000, 1, PaymentMethods.CASH, 10_000, 0, null, at, "eq-x", null, "Ana")
            val id = cloud.db.saleQueries.lastId().executeAsOne()
            cloud.db.saleQueries.insertItem(id, null, "Arroz", "A1", 1.0, 10_000, 5_000, 1, "", 1.0, null)
            return id
        }
        lateinit var ids: List<Long>
        cloud.db.transaction {
            ids = listOf(sale(1, now - 300 * day), sale(2, now - 250 * day), sale(3, now - 200 * day), sale(4, now - 150 * day), sale(5, now - 2 * day))
            cloud.db.saleQueries.setCredit(4_000, now - 120 * day, ids[3])   // vieja, pero con saldo por cobrar
            cloud.db.stockMoveQueries.insert(1, "ENTRY", 5.0, "Vieja", now - 200 * day, "Ana", 0, 5.0)
            cloud.db.stockMoveQueries.insert(1, "ENTRY", 5.0, "Nueva", now - day, "Ana", 0, 10.0)
            cloud.db.auditQueries.insert("Vieja", "", "Ana", "PC", now - 200 * day)
        }
        // Muchos cambios a la misma venta: la nube los compacta en uno y lo que ve un equipo no cambia.
        repeat(5) { cloud.db.saleQueries.setCredit(4_000L + it, now - 120 * day, ids[3]) }
        val before = cloud.changesSince(0, 10_000).map { it.tbl to it.rowKey }.toSet()
        assertTrue(server.compactAll() >= 5)
        assertEquals(before, cloud.changesSince(0, 10_000).map { it.tbl to it.rowKey }.toSet())

        // Equipo nuevo: solo lo reciente y lo que falta por cobrar.
        val creds = CloudClient.login(url, LoginRequest("historial@tienda.com", "Mostrador2026", "Celular", "Android"))
        val (d, cd) = device(creds)
        cd.pull()
        assertEquals(setOf(ids[3], ids[4]), d.db.saleQueries.selectRecent(100).executeAsList().map { it.id }.toSet())
        assertEquals(listOf("Nueva"), d.db.stockMoveQueries.selectByProduct(1).executeAsList().map { it.note })
        assertTrue(d.db.auditQueries.between(0, Long.MAX_VALUE).executeAsList().none { it.action == "Vieja" })
        assertEquals(4_004L, d.db.saleQueries.selectById(ids[3]).executeAsOne().balance)

        // Abrir una venta vieja: se trae de la nube con sus artículos.
        assertEquals(3L, d.saleById(ids[2])!!.number)
        assertEquals(1, d.saleItems(ids[2]).size)
        assertEquals(2L, d.saleByNumber(2)!!.number)
        // "Ver ventas anteriores", por partes.
        val (n1, oldest1) = d.fetchOlderSales(now - 90 * day, limit = 2)
        assertEquals(2, n1)                       // la 4 (a crédito) y la 3
        val (n2, _) = d.fetchOlderSales(oldest1!!, limit = 2)
        assertEquals(2, n2)                       // la 2 y la 1
        assertEquals(0, d.fetchOlderSales(now - 400 * day).first)
        assertEquals(5, d.db.saleQueries.selectRecent(100).executeAsList().size)

        // Mantenimiento del equipo: lo de más de 90 días se va, menos lo que falta por cobrar.
        assertEquals(3L, d.pruneOldHistory())
        assertEquals(setOf(ids[3], ids[4]), d.db.saleQueries.selectRecent(100).executeAsList().map { it.id }.toSet())
        assertTrue(d.db.saleQueries.itemsBySale(ids[0]).executeAsList().isEmpty())
        // La nube nunca borra nada.
        assertEquals(0L, cloud.pruneOldHistory())
        assertEquals(5, cloud.db.saleQueries.selectRecent(100).executeAsList().size)
    }

    @Test
    fun variosNegociosYCerrarSesionDeLaCuenta(): Unit = runBlocking {
        val first = CloudClient.signup(url, SignupRequest("multi@tienda.com", "Mostrador2026", "Bladimir", "Repuestos Sánchez", "PHONES", "1234", "Caja 1", "Android"))
        assertEquals(listOf("Repuestos Sánchez"), CloudClient.businesses(url, "multi@tienda.com", "Mostrador2026").map { it.name })
        // Contraseña mala: no muestra los negocios.
        val bad = runCatching { CloudClient.businesses(url, "multi@tienda.com", "otra-2026") }.exceptionOrNull()
        assertTrue(bad is HttpStatusException && bad.code == 401)
        // Otro negocio con la misma cuenta: con su administrador y este equipo autorizado.
        val second = CloudClient.newBusiness(url, com.vitrinapos.net.NewBusinessRequest("multi@tienda.com", "Mostrador2026", "Colmado La Esquina", "COLMADO", "Bladimir", "5678", "PC", "Windows"))
        assertEquals("Colmado La Esquina", second.businessName)
        val list = CloudClient.businesses(url, "multi@tienda.com", "Mostrador2026")
        assertEquals(setOf("Repuestos Sánchez", "Colmado La Esquina"), list.map { it.name }.toSet())
        assertTrue(list.all { it.planName.isNotBlank() && it.devices == 1 })
        // Un equipo nuevo entra eligiendo el segundo negocio y recibe sus datos (no los del primero).
        val creds = CloudClient.login(url, LoginRequest("multi@tienda.com", "Mostrador2026", "Celular", "Android", second.businessId))
        val (d, cd) = device(creds)
        cd.pull()
        assertEquals("Colmado La Esquina", d.db.settingQueries.selectAll().executeAsList().first { it.key == "businessName" }.content.trim('"'))
        assertEquals("Bladimir", d.db.appUserQueries.selectAll().executeAsList().single().name)
        // "Cerrar sesión de la cuenta": el equipo se da de baja y ya no cuenta en el plan.
        cd.leave()
        val after = CloudClient.businesses(url, "multi@tienda.com", "Mostrador2026").first { it.id == second.businessId }
        assertEquals(1, after.devices)
        val denied = runCatching { CloudClient(d, url, creds.deviceId, creds.deviceSecret).ensureDeviceToken() }.exceptionOrNull()
        assertTrue(denied is HttpStatusException && denied.code == 401)
        assertTrue(first.deviceId.isNotBlank())
    }

    @Test
    fun dosEquiposVentaSinConexionYMigracion(): Unit = runBlocking {
        val creds = CloudClient.signup(url, SignupRequest("dueno@tienda.com", "Mostrador2026", "Bladimir", "Mi Tienda", "PHONES", "1234", "Caja 1", "Android"))
        val (a, ca) = device(creds)
        ca.pull()
        assertEquals("pro", ca.plan.value?.plan)
        assertEquals("Mi Tienda", a.settings.value.businessName.ifBlank { a.db.settingQueries.selectAll().executeAsList().first { it.key == "businessName" }.content })
        val admin = a.db.appUserQueries.selectAll().executeAsList().single()
        a.currentUser.value = admin

        // Sin entrar con el PIN en la nube, el servidor no deja operar.
        val noPin = runCatching { a.openCashSession(100000) }.exceptionOrNull()
        assertTrue(noPin is HttpStatusException && noPin.code == 401 && noPin.message!!.contains("PIN"), "$noPin")
        assertTrue(ca.loginUser(admin.id, "1234"))
        assertTrue(!ca.loginUser(admin.id, "0000"))
        assertTrue(ca.loginUser(admin.id, "1234"))

        // Caja 1: abre caja, crea un producto y vende; todo pasa por la nube.
        a.openCashSession(100000)
        val pid = a.saveProduct(ProductDraft(null, "Cargador USB-C", "CRG-1", null, null, 30000, 85000, 10.0, 1.0, "und", true, true, null, ""))
        waitFor("el producto llega a la copia local") { a.db.productQueries.selectById(pid).executeAsOneOrNull() != null }
        val p = a.db.productQueries.selectById(pid).executeAsOne()
        a.recordSale(listOf(CartLine.of(p, 2.0)), null, 0, PaymentMethods.CASH, 200000, null)
        assertEquals(8.0, server.tenants.repo(creds.businessId).db.productQueries.selectById(pid).executeAsOne().stock)

        // Caja 2: el dueño la autoriza con su correo; recibe todo.
        val creds2 = CloudClient.login(url, LoginRequest("dueno@tienda.com", "Mostrador2026", "Caja 2", "Windows"))
        val (b, cb) = device(creds2)
        cb.start()
        waitFor("la caja 2 recibe la venta y el stock") {
            b.db.saleQueries.selectRecent(10).executeAsList().size == 1 && b.db.productQueries.selectById(pid).executeAsOneOrNull()?.stock == 8.0
        }
        b.currentUser.value = b.db.appUserQueries.selectAll().executeAsList().single()
        assertTrue(cb.loginUser(admin.id, "1234"))
        b.openCashSession(50000)

        // Sin conexión: la caja 2 vende con su copia y lo envía al volver la red.
        val offline = CloudClient(b, "http://127.0.0.1:1", creds2.deviceId, creds2.deviceSecret)
        b.remote = offline
        val pb = b.db.productQueries.selectById(pid).executeAsOne()
        val provisional = b.recordSale(listOf(CartLine.of(pb, 1.0)), null, 0, PaymentMethods.CASH, 100000, null)
        assertTrue(provisional < 0, "venta provisional")
        assertEquals(1L, b.pendingSales.value.let { b.db.syncQueries.outboxCount().executeAsOne() })
        b.remote = cb
        cb.flushOutbox()
        assertEquals(7.0, server.tenants.repo(creds.businessId).db.productQueries.selectById(pid).executeAsOne().stock)
        waitFor("la caja 1 ve la venta sin conexión") { a.db.saleQueries.selectRecent(10).executeAsList().size == 2.also { runBlocking { ca.pull() } } }
        // El servidor anotó en la actividad el usuario y el equipo verificados.
        assertTrue(server.tenants.repo(creds.businessId).activity(0, Long.MAX_VALUE).any { it.action == "Abrió la caja" && it.device == "Caja 2" })

        // El dueño quita la caja 2: deja de tener acceso.
        val ownerTok = CloudClient.ownerLogin(url, OwnerLoginRequest("dueno@tienda.com", "Mostrador2026")).token
        CloudClient.http(url, "POST", "/v1/equipos/${creds2.deviceId}/quitar", "{}".toByteArray(), "application/json", ownerTok, null, 10_000)
        val denied = runCatching { CloudClient(b, url, creds2.deviceId, creds2.deviceSecret).ensureDeviceToken() }.exceptionOrNull()
        assertTrue(denied is HttpStatusException && denied.code == 401)

        // "Pasar mis datos a la nube": una tienda que trabajaba sola sube su base a una cuenta nueva.
        val localDir = Files.createTempDirectory("tienda-sola").toFile()
        val local = Repository(ServerPlatform(localDir, Secure.bytes(32)))
        local.saveProduct(ProductDraft(null, "Funda A54", "FND-1", null, null, 10000, 30000, 5.0, 1.0, "und", true, true, null, ""))
        local.saveProduct(ProductDraft(null, "Mica 13", "MIC-1", null, null, 5000, 25000, 3.0, 1.0, "und", true, true, null, ""))
        local.saveUser(null, "Ana", "4321", com.vitrinapos.data.Roles.ADMIN, true)
        local.checkpoint()
        val dbFile = File(localDir, "negocio.db")
        val creds3 = CloudClient.signup(url, SignupRequest("tienda2@x.com", "Mostrador2026", "Ana", "Tienda Dos", "COLMADO", "4321", "Celular", "Android"))
        val owner2 = CloudClient.ownerLogin(url, OwnerLoginRequest("tienda2@x.com", "Mostrador2026"))
        CloudClient.uploadDatabase(url, owner2.token, dbFile)
        // Una segunda subida ya no se acepta (no pisa datos de la nube).
        val again = runCatching { CloudClient.uploadDatabase(url, owner2.token, dbFile) }.exceptionOrNull()
        assertTrue(again is HttpStatusException && again.code == 409)
        val (d, cd) = device(creds3)
        cd.pull()
        assertEquals(setOf("FND-1", "MIC-1"), d.db.productQueries.selectActive().executeAsList().map { it.code }.toSet())
        assertEquals("Ana", d.db.appUserQueries.selectAll().executeAsList().single().name)
        local.close()
    }

    // ---------------- Facturación electrónica en la nube (2.4a) ----------------

    private val certPw = "clave-de-prueba"
    private val p12: ByteArray by lazy { makeP12("CN=MARIA PEREZ, SERIALNUMBER=00113918205, C=DO") }

    private fun makeP12(dname: String): ByteArray {
        val f = File(Files.createTempDirectory("c").toFile(), "c.p12")
        val keytool = File(System.getProperty("java.home"), "bin/keytool").path
        val p = ProcessBuilder(keytool, "-genkeypair", "-alias", "f", "-keyalg", "RSA", "-keysize", "2048", "-dname",
            dname, "-validity", "365", "-storetype", "PKCS12",
            "-keystore", f.path, "-storepass", certPw, "-keypass", certPw).redirectErrorStream(true).start()
        p.inputStream.readBytes(); check(p.waitFor() == 0)
        return f.readBytes()
    }

    private fun keytool(vararg args: String) {
        val p = ProcessBuilder(listOf(File(System.getProperty("java.home"), "bin/keytool").path) + args).redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readText()
        check(p.waitFor() == 0) { out }
    }

    /** Entidad certificadora de prueba: su llave en ca.p12 y su certificado en ca.pem (la carpeta sirve de lista de autorizadas). */
    private fun makeCa(name: String): File {
        val dir = Files.createTempDirectory("ca").toFile()
        keytool("-genkeypair", "-alias", "ca", "-keyalg", "RSA", "-keysize", "2048", "-dname", "CN=$name, O=Pruebas, C=DO", "-ext", "bc:c",
            "-validity", "3650", "-storetype", "PKCS12", "-keystore", "$dir/ca.p12", "-storepass", certPw, "-keypass", certPw)
        keytool("-exportcert", "-alias", "ca", "-rfc", "-keystore", "$dir/ca.p12", "-storepass", certPw, "-file", "$dir/ca.pem")
        return dir
    }

    /** Certificado emitido por la entidad [ca] (con el RNC o la cédula en el SERIALNUMBER). */
    private fun makeIssuedCert(ca: File, dname: String): com.vitrinapos.fiscal.FiscalCertificate {
        val d = Files.createTempDirectory("c").toFile()
        val ks = "$d/c.p12"
        keytool("-genkeypair", "-alias", "f", "-keyalg", "RSA", "-keysize", "2048", "-dname", dname, "-validity", "365",
            "-storetype", "PKCS12", "-keystore", ks, "-storepass", certPw, "-keypass", certPw)
        keytool("-certreq", "-alias", "f", "-keystore", ks, "-storepass", certPw, "-file", "$d/c.csr")
        keytool("-gencert", "-alias", "ca", "-keystore", "$ca/ca.p12", "-storepass", certPw, "-infile", "$d/c.csr", "-outfile", "$d/c.cer", "-validity", "365", "-rfc")
        keytool("-importcert", "-alias", "ca", "-keystore", ks, "-storepass", certPw, "-file", "$ca/ca.pem", "-noprompt")
        keytool("-importcert", "-alias", "f", "-keystore", ks, "-storepass", certPw, "-file", "$d/c.cer", "-noprompt")
        return com.vitrinapos.fiscal.FiscalCertificate.load(java.io.ByteArrayInputStream(File(ks).readBytes()), certPw.toCharArray())
    }

    /** DGII de mentira: comprueba la firma, acepta todo y anota lo que recibe. */
    class FakeDgii : com.vitrinapos.fiscal.DgiiClient.Http {
        val received = java.util.Collections.synchronizedList(mutableListOf<String>())
        val approvals = java.util.Collections.synchronizedList(mutableListOf<String>())
        val delivered = java.util.Collections.synchronizedList(mutableListOf<Pair<String, String>>())
        val deliveredEcf = java.util.Collections.synchronizedList(mutableListOf<String>())
        @Volatile var receptionDown = false
        val ecfStates = java.util.concurrent.ConcurrentHashMap<String, String>()
        var ackSigner: ((String) -> String)? = null
        override fun get(url: String, headers: Map<String, String>): Pair<Int, String> = when {
            url.endsWith("/semilla") -> 200 to """<?xml version="1.0" encoding="utf-8"?><SemillaModel xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"><valor>abc</valor><fecha>2026-11-26T10:00:00-04:00</fecha></SemillaModel>"""
            url.contains("consultaresultado") -> 200 to """{"trackId":"t","codigo":1,"estado":"Aceptado","mensajes":[]}"""
            // Consulta Estado e-CF (facturas recibidas): las que están en [ecfStates] (e-NCF -> monto); las demás, no encontradas.
            url.contains("consultaestado") -> 200 to (ecfStates[Regex("ncfelectronico=([A-Z0-9]+)").find(url)?.groupValues?.get(1)]
                ?.let { """{"codigo":1,"estado":"Aceptado","montoTotal":$it}""" } ?: """{"codigo":0,"estado":"No encontrado"}""")
            url.contains("consultadirectorio") -> 200 to (if (url.contains("RNC=131880600"))
                """[{"nombre":"TECNOIMPORT SRL","rnc":"131880600","urlRecepcion":"https://proveedor.example/rec","urlAceptacion":"https://proveedor.example/rec","urlOpcional":""}]""" else "[]")
            else -> 404 to ""
        }
        override fun postXml(url: String, fileName: String, xml: String, headers: Map<String, String>): Pair<Int, String> {
            if (url.endsWith("validarsemilla")) {
                check(com.vitrinapos.fiscal.XmlSigner.verify(xml)) { "semilla mal firmada" }
                return 200 to """{"token":"tok","expira":"2099-01-01T00:00:00Z","expedido":"2026-11-26T00:00:00Z"}"""
            }
            if (url.startsWith("https://proveedor.example/") && url.endsWith("/fe/recepcion/api/ecf")) {
                // El receptor del cliente: responde su acuse de recibo firmado (o está caído).
                if (receptionDown) return 503 to "Servicio no disponible"
                deliveredEcf += fileName
                val encf = Regex("E\\d{12}").find(xml)!!.value
                val ack = com.vitrinapos.fiscal.Receptor.arecf("101010632", "131880600", encf, 0, null, System.currentTimeMillis())
                return 200 to (ackSigner?.invoke(ack) ?: ack)
            }
            if (url.startsWith("https://proveedor.example/")) { delivered += fileName to xml; return 200 to "" }
            check(headers["Authorization"] == "Bearer tok")
            if (url.contains("aprobacioncomercial/api/aprobacioncomercial")) { approvals += xml; return 200 to """{"mensaje":["ok"],"estado":"Aceptado","codigo":"1"}""" }
            check(com.vitrinapos.fiscal.XmlSigner.verify(xml)) { "documento mal firmado" }
            received += fileName
            return if (url.contains("recepcionfc")) 200 to """{"codigo":1,"estado":"Aceptado","mensajes":[],"encf":"x","secuenciaUtilizada":true}"""
            else 200 to """{"trackId":"track-${received.size}","error":"","mensaje":""}"""
        }
    }

    @Test
    fun facturacionElectronicaEnLaNube(): Unit = runBlocking {
        val dgii = FakeDgii()
        server.tenants.onOpen = { _, r -> r.fiscal.http = dgii }
        val creds = CloudClient.signup(url, SignupRequest("fe@tienda.com", "Mostrador2026", "Bladimir", "Repuestos Sánchez", "PHONES", "1234", "Caja 1", "Android"))
        val (a, ca) = device(creds)
        a.fiscal.copyFetcher = { ca.certificateCopy() }
        ca.pull()
        val admin = a.db.appUserQueries.selectAll().executeAsList().single()
        a.currentUser.value = admin
        assertTrue(ca.loginUser(admin.id, "1234"))
        assertTrue(a.fiscal.cloudMode)
        a.saveSettings(a.settings.value.copy(fiscalRnc = "101010632", fiscalName = "REPUESTOS SANCHEZ SRL", fiscalAddress = "Av. Duarte #45",
            taxRate = 18.0, pricesIncludeTax = true, fiscalBlockSize = 20))
        ca.pull()
        assertEquals(listOf("Certificado digital en la nube"), a.fiscal.missing())

        // Un vendedor no puede subir el certificado; una contraseña equivocada tampoco pasa.
        val sellerId = a.saveUser(null, "Pedro", "5555", com.vitrinapos.data.Roles.SELLER, true)
        // El vendedor es quien está trabajando en el equipo (la sesión en la nube es de quien está adentro).
        a.currentUser.value = a.db.appUserQueries.selectById(sellerId).executeAsOne()
        assertTrue(ca.loginUser(sellerId, "5555"))
        val denied = runCatching { ca.uploadCertificate(p12, certPw) }.exceptionOrNull()
        assertTrue(denied is HttpStatusException && denied.code == 403, "$denied")
        a.currentUser.value = admin
        assertTrue(ca.loginUser(admin.id, "1234"))
        val badPw = runCatching { ca.uploadCertificate(p12, "otra") }.exceptionOrNull()
        assertTrue(badPw is HttpStatusException && badPw.code in 400..499, "$badPw")

        // El administrador lo sube una vez: la nube lo guarda y todos los equipos lo ven.
        assertTrue(ca.uploadCertificate(p12, certPw).message.contains("MARIA PEREZ"))
        ca.pull()
        assertEquals("MARIA PEREZ", a.fiscal.cloudCert?.holder)
        assertEquals("Bladimir", a.fiscal.cloudCert?.by)
        assertTrue(a.fiscal.missing().isEmpty(), a.fiscal.missing().toString())
        assertTrue(ca.testDgii().message.contains("aceptó"))
        // Un equipo no puede hacerse pasar por la nube cambiando el resumen del certificado.
        a.updateSettings { it.copy(fiscalCloudCert = "falso|1|x|0|0|x|x|0") }
        ca.pull()
        assertEquals("MARIA PEREZ", a.fiscal.cloudCert?.holder)

        val exp = System.currentTimeMillis() + 300L * 86_400_000L
        a.saveFiscalRange(32, 1, 1000, exp)
        a.saveFiscalRange(31, 1, 100, exp)
        a.saveFiscalRange(34, 1, 100, null)
        a.updateSettings { it.copy(fiscalEnabled = true) }
        a.openCashSession(0)
        val pid = a.saveProduct(ProductDraft(null, "Cargador USB-C", "CRG-1", null, null, 30000, 85000, 10.0, 1.0, "und", true, true, null, ""))
        ca.pull()

        // Con internet: la nube firma el comprobante y lo envía a la DGII (aunque los equipos estén apagados).
        val s1 = a.recordSale(listOf(CartLine.of(a.productById(pid)!!, 1.0)), null, 0, PaymentMethods.CASH, 100000, null)
        val cloudRepo = server.tenants.repo(creds.businessId)
        val d1 = cloudRepo.ecfForSale(s1).single()
        assertEquals("E320000000001", d1.encf)
        assertTrue(com.vitrinapos.fiscal.XmlSigner.verify(d1.xml))
        ca.pull()
        assertEquals("E320000000001", a.ecfForSale(s1).single().encf, "el equipo recibe el comprobante para el ticket")
        assertEquals(1, cloudRepo.fiscal.sendPending())
        assertEquals(1, dgii.received.size)
        ca.pull()
        assertEquals(com.vitrinapos.data.EcfStatus.ACCEPTED, a.ecfForSale(s1).single().status)
        assertEquals(0, a.fiscal.sendPending(), "en la nube el equipo no envía a la DGII")

        // Sin internet y sin copia del certificado: no se factura y la venta no se guarda.
        val offline = CloudClient(a, "http://127.0.0.1:1", creds.deviceId, creds.deviceSecret)
        a.remote = offline
        val salesBefore = a.db.saleQueries.selectRecent(100).executeAsList().size
        val noCopy = runCatching { a.recordSale(listOf(CartLine.of(a.productById(pid)!!, 1.0)), null, 0, PaymentMethods.CASH, 100000, null) }.exceptionOrNull()
        assertEquals(com.vitrinapos.data.Fiscal.NO_COPY, noCopy?.message)
        assertEquals(salesBefore, a.db.saleQueries.selectRecent(100).executeAsList().size)
        a.remote = ca

        // El administrador permite firmar sin internet: el equipo recibe su copia y su bloque de números.
        a.updateSettings { it.copy(fiscalCertOnClients = true) }
        ca.pull()
        a.fiscal.syncCloudCopy()
        assertEquals("MARIA PEREZ", a.fiscal.certificate.value?.holder)
        ca.pull()
        assertEquals(listOf("Caja 1"), a.fiscal.certCopies.map { it.name })
        a.fiscal.ensureOfflineNumbers()
        ca.pull()
        assertEquals(20L, a.fiscal.freeNumbers(com.vitrinapos.fiscal.EcfType.CONSUMO))

        // Sin internet: firma con su copia; al volver la red, la nube lo envía.
        a.remote = offline
        val prov = a.recordSale(listOf(CartLine.of(a.productById(pid)!!, 1.0)), null, 0, PaymentMethods.CASH, 100000, null)
        assertTrue(prov < 0)
        val offDoc = a.ecfForSale(prov).single()
        assertEquals("E320000000021", offDoc.encf, "un bloque propio: no choca con los números de la nube")
        a.remote = ca
        ca.flushOutbox()
        assertEquals(com.vitrinapos.data.EcfStatus.SIGNED, cloudRepo.fiscal.let { cloudRepo.db.fiscalQueries.docByEncf("E320000000021").executeAsOne().status })
        assertEquals(1, cloudRepo.fiscal.sendPending())
        assertEquals(2, dgii.received.size)

        // Al apagar "Firmar sin internet", el equipo borra su copia.
        a.updateSettings { it.copy(fiscalCertOnClients = false, fiscalCertCopies = "") }
        ca.pull()
        a.fiscal.syncCloudCopy()
        assertEquals(null, a.fiscal.certificate.value)

        // El panel ve la facturación del negocio.
        val list = Json.parseToJsonElement(String(CloudClient.http(url, "GET", "/admin/v1/negocios", null, "application/json", "admin-x", null, 10_000))).jsonArray
        val biz = list.single { it.jsonObject["id"]!!.jsonPrimitive.long == creds.businessId }.jsonObject
        assertEquals("true", biz["fiscalOn"]!!.jsonPrimitive.content)
        assertEquals(2, biz["ecfAccepted"]!!.jsonPrimitive.int)
        assertEquals("MARIA PEREZ", biz["certHolder"]!!.jsonPrimitive.content)

        // Quitar el certificado de la nube.
        ca.removeCertificate()
        ca.pull()
        assertEquals(null, a.fiscal.cloudCert)
        assertEquals(listOf("Certificado digital en la nube"), a.fiscal.missing())

        // "Pasar mis datos a la nube" con facturación: suben la base, el certificado y lo que falta por enviar.
        val localDir = Files.createTempDirectory("tienda-fe").toFile()
        val local = Repository(ServerPlatform(localDir, Secure.bytes(32)))
        local.fiscal.http = FakeDgii()
        local.saveSettings(local.settings.value.copy(businessName = "Tienda FE", fiscalEnabled = true, fiscalRnc = "101010632", fiscalName = "TIENDA FE SRL",
            fiscalAddress = "Calle 1", taxRate = 18.0, pricesIncludeTax = true, fiscalBlockSize = 20))
        local.fiscal.installCertificate(p12, certPw.toCharArray())
        local.saveFiscalRange(32, 1, 1000, exp)
        local.saveUser(null, "Ana", "4321", com.vitrinapos.data.Roles.ADMIN, true)
        local.currentUser.value = local.db.appUserQueries.selectAll().executeAsList().single()
        local.openCashSession(0)
        val lp = local.saveProduct(ProductDraft(null, "Funda", "FND-1", null, null, 10000, 30000, 5.0, 1.0, "und", true, true, null, ""))
        val ls = local.recordSale(listOf(CartLine.of(local.productById(lp)!!, 1.0)), null, 0, PaymentMethods.CASH, 100000, null)
        assertEquals("E320000000001", local.ecfForSale(ls).single().encf)
        local.checkpoint()
        val raw = local.fiscal.certificateForDevices()!!
        val creds3 = CloudClient.signup(url, SignupRequest("fe2@x.com", "Mostrador2026", "Ana", "Tienda FE", "PHONES", "4321", "Celular", "Android"))
        val owner = CloudClient.ownerLogin(url, OwnerLoginRequest("fe2@x.com", "Mostrador2026"))
        CloudClient.uploadDatabase(url, owner.token, File(localDir, "negocio.db"))
        val split = raw.indexOf(0)
        CloudClient.uploadCertificateAsOwner(url, owner.token, raw.copyOfRange(split + 1, raw.size), String(raw, 0, split, Charsets.UTF_8))
        local.close()
        val cloud3 = server.tenants.repo(creds3.businessId)
        assertEquals("MARIA PEREZ", cloud3.fiscal.cloudCert?.holder)
        val before = dgii.received.size
        assertEquals(1, cloud3.fiscal.sendPending(), "la nube envía el comprobante que quedó pendiente en el equipo")
        assertEquals(before + 1, dgii.received.size)
        val (d, cd) = device(creds3)
        cd.pull()
        d.currentUser.value = d.db.appUserQueries.selectAll().executeAsList().single()
        assertTrue(cd.loginUser(d.currentUser.value!!.id, "4321"))
        d.openCashSession(0)
        val s3 = d.recordSale(listOf(CartLine.of(d.productById(lp)!!, 1.0)), null, 0, PaymentMethods.CASH, 100000, null)
        assertEquals("E320000000021", cloud3.ecfForSale(s3).single().encf, "la nube sigue la numeración sin repetir")
    }

    // ---------------- Receptor electrónico (2.4b) ----------------

    private fun xsd(name: String, xml: String) {
        javax.xml.validation.SchemaFactory.newInstance(javax.xml.XMLConstants.W3C_XML_SCHEMA_NS_URI)
            .newSchema(CloudEndToEndTest::class.java.getResource("/dgii-xsd/$name")!!)
            .newValidator().validate(javax.xml.transform.stream.StreamSource(java.io.StringReader(xml)))
    }

    @Test
    fun receptorElectronico(): Unit = runBlocking {
        // La lista de entidades certificadoras autorizadas (aquí, la de prueba).
        val authority = makeCa("CA DE PRUEBA")
        System.setProperty("vitrina.dgiiCaDir", authority.path)
        try { receptor(authority) } finally { System.clearProperty("vitrina.dgiiCaDir") }
    }

    private suspend fun receptor(authority: File) {
        val dgii = FakeDgii()
        server.tenants.onOpen = { _, r -> r.fiscal.http = dgii }
        val creds = CloudClient.signup(url, SignupRequest("rec@tienda.com", "Mostrador2026", "Bladimir", "Repuestos Sánchez", "PHONES", "1234", "Caja 1", "Android"))
        val (a, ca) = device(creds)
        ca.pull()
        val admin = a.db.appUserQueries.selectAll().executeAsList().single()
        a.currentUser.value = admin
        assertTrue(ca.loginUser(admin.id, "1234"))
        a.saveSettings(a.settings.value.copy(fiscalRnc = "101010632", fiscalName = "REPUESTOS SANCHEZ SRL", fiscalAddress = "Av. Duarte #45",
            taxRate = 18.0, pricesIncludeTax = true, fiscalBlockSize = 20, fiscalEnabled = true))
        assertEquals(creds.businessId, server.control.receptorBusiness("101010632"), "el RNC queda anotado para recibir facturas")
        ca.uploadCertificate(p12, certPw)
        ca.pull()
        val cloudRepo = server.tenants.repo(creds.businessId)
        val http = com.vitrinapos.fiscal.DgiiClient.Http.Default
        val base = "$url/dgii/101010632"

        // El suplidor (otro contribuyente, con su propio certificado de una entidad autorizada y su RNC) se autentica.
        val supplier = makeIssuedCert(authority, "CN=JUAN DIAZ, SERIALNUMBER=131880600, O=TECNOIMPORT SRL, C=DO")
        val (c1, seed) = http.get("$base/fe/autenticacion/api/semilla", emptyMap())
        assertEquals(200, c1); assertTrue(seed.contains("<valor>"))
        // Con un certificado auto-firmado (cualquiera puede hacerse uno) no se da token.
        val selfSigned = com.vitrinapos.fiscal.FiscalCertificate.load(java.io.ByteArrayInputStream(makeP12("CN=TECNOIMPORT SRL, SERIALNUMBER=131880600, C=DO")), certPw.toCharArray())
        val seedX = http.get("$base/fe/autenticacion/api/semilla", emptyMap()).second
        assertEquals(401, http.postXml("$base/fe/autenticacion/api/validacioncertificado", "semilla.xml", selfSigned.sign(seedX).xml, emptyMap()).first)
        // Ni con uno de una entidad que no está en la lista.
        val outsider = makeIssuedCert(makeCa("OTRA CA"), "CN=JUAN DIAZ, SERIALNUMBER=131880600, C=DO")
        val seedY = http.get("$base/fe/autenticacion/api/semilla", emptyMap()).second
        assertEquals(401, http.postXml("$base/fe/autenticacion/api/validacioncertificado", "semilla.xml", outsider.sign(seedY).xml, emptyMap()).first)
        val (c2, tok) = http.postXml("$base/fe/autenticacion/api/validacioncertificado", "semilla.xml", supplier.sign(seed).xml, emptyMap())
        assertEquals(200, c2, tok)
        val token = Json.parseToJsonElement(tok).jsonObject["token"]!!.jsonPrimitive.content
        val auth = mapOf("Authorization" to "Bearer $token")
        // Una semilla ya usada no sirve otra vez.
        assertEquals(401, http.postXml("$base/fe/autenticacion/api/validacioncertificado", "semilla.xml", supplier.sign(seed).xml, emptyMap()).first)

        // Su factura de crédito fiscal (E31) para este negocio.
        fun ecf(n: Long, buyer: String = "101010632", signer: com.vitrinapos.fiscal.FiscalCertificate = supplier): String {
            val draft = com.vitrinapos.fiscal.EcfDraft(
                type = com.vitrinapos.fiscal.EcfType.CREDITO_FISCAL, encf = com.vitrinapos.fiscal.Ecf.encf(com.vitrinapos.fiscal.EcfType.CREDITO_FISCAL, n),
                emitter = com.vitrinapos.fiscal.EcfEmitter("131880600", "TECNOIMPORT SRL", "TecnoImport", "Calle 1, Santiago", "809-555-0177", ""),
                buyer = com.vitrinapos.fiscal.EcfBuyer(buyer, "REPUESTOS SANCHEZ SRL"),
                lines = listOf(com.vitrinapos.fiscal.EcfLine("Cargador USB-C 20 W", "CRG-020", 20.0, 45000, taxable = true)),
                pricesIncludeTax = false, issuedAt = System.currentTimeMillis(), sequenceExpires = System.currentTimeMillis() + 300L * 86_400_000L,
                payments = listOf(com.vitrinapos.fiscal.EcfPayment(com.vitrinapos.fiscal.EcfPay.CASH, 1_062_000)),
            )
            return signer.sign(com.vitrinapos.fiscal.Ecf.xml(draft, System.currentTimeMillis())).xml
        }
        fun estado(ack: String) = Regex("<Estado>(\\d)</Estado>").find(ack)!!.groupValues[1].toInt()
        fun motivo(ack: String) = Regex("<CodigoMotivoNoRecibido>(\\d)</CodigoMotivoNoRecibido>").find(ack)?.groupValues?.get(1)?.toInt()

        val invoice = ecf(4521)
        assertEquals(401, http.postXml("$base/fe/recepcion/api/ecf", "131880600E310000004521.xml", invoice, emptyMap()).first, "sin token no se recibe")
        // Sin distinguir mayúsculas, como pide la DGII.
        val (c3, ack) = http.postXml("$base/FE/Recepcion/API/ecf", "131880600E310000004521.xml", invoice, auth)
        assertEquals(200, c3, ack)
        assertEquals(0, estado(ack))
        assertTrue(com.vitrinapos.fiscal.XmlSigner.verify(ack), "el acuse va firmado por el negocio")
        xsd("arecf.xsd", ack)
        // Otra vez la misma: envío duplicado.
        val dup = http.postXml("$base/fe/recepcion/api/ecf", "x.xml", invoice, auth).second
        assertEquals(1, estado(dup)); assertEquals(3, motivo(dup))
        // Para otro comprador: no corresponde.
        val other = http.postXml("$base/fe/recepcion/api/ecf", "x.xml", ecf(4522, buyer = "131000000"), auth).second
        assertEquals(1, estado(other)); assertEquals(4, motivo(other))
        // Alterada después de firmar: error de firma.
        val tampered = http.postXml("$base/fe/recepcion/api/ecf", "x.xml", ecf(4523).replace("<MontoTotal>", "<MontoTotal>1"), auth).second
        assertEquals(1, estado(tampered)); assertEquals(2, motivo(tampered))
        // Firmada con un certificado auto-firmado o de una entidad no autorizada: error de firma.
        val fake = http.postXml("$base/fe/recepcion/api/ecf", "x.xml", ecf(4524, signer = selfSigned), auth).second
        assertEquals(1, estado(fake)); assertEquals(2, motivo(fake))
        val untrusted = http.postXml("$base/fe/recepcion/api/ecf", "x.xml", ecf(4526, signer = outsider), auth).second
        assertEquals(1, estado(untrusted)); assertEquals(2, motivo(untrusted))
        assertEquals(1, cloudRepo.db.ecfReceivedQueries.recent(10).executeAsList().size, "ninguna de esas se guardó")
        // El certificado de la persona que firma (trae su cédula, no el RNC de la empresa) se recibe: queda por verificar
        // con la DGII antes de pasar a cuentas por pagar.
        val stranger = makeIssuedCert(authority, "CN=PEDRO GOMEZ, SERIALNUMBER=00100000001, C=DO")
        val person = stranger
        val byPerson = http.postXml("$base/fe/recepcion/api/ecf", "x.xml", ecf(4525, signer = person), auth).second
        assertEquals(0, estado(byPerson))
        assertEquals("PENDING", cloudRepo.db.ecfReceivedQueries.recent(10).executeAsList().single { it.encf == "E310000004525" }.dgiiCheck)
        // (se quita para seguir la prueba con una sola recibida)
        cloudRepo.driver.execute(null, "DELETE FROM ecfReceived WHERE encf = 'E310000004525'", 0)
        assertEquals(404, http.get("$url/dgii/999999999/fe/autenticacion/api/semilla", emptyMap()).first)

        // La recibida queda por verificar hasta que la DGII confirme que existe.
        assertEquals("PENDING", cloudRepo.db.ecfReceivedQueries.recent(10).executeAsOne().dgiiCheck)
        cloudRepo.fiscal.sendPending()
        assertEquals("PENDING", cloudRepo.db.ecfReceivedQueries.recent(10).executeAsOne().dgiiCheck, "la DGII todavía no la tiene")
        dgii.ecfStates["E310000004521"] = com.vitrinapos.fiscal.Receptor.readEcf(invoice)!!.totalText
        cloudRepo.fiscal.sendPending(com.vitrinapos.data.Time.now() + 120_000)
        assertEquals("OK", cloudRepo.db.ecfReceivedQueries.recent(10).executeAsOne().dgiiCheck)

        // El equipo la ve en "Facturas recibidas" y la rechaza; la nube firma la respuesta.
        ca.pull()
        val rec = a.db.ecfReceivedQueries.recent(10).executeAsList().single()
        assertEquals("E310000004521", rec.encf); assertEquals("TECNOIMPORT SRL", rec.issuerName); assertEquals("PENDING", rec.status)
        assertTrue(rec.total > 0 && rec.tax > 0)
        val noReason = runCatching { a.answerReceivedEcf(rec.id, false, "") }.exceptionOrNull()
        assertTrue(noReason?.message?.contains("motivo") == true, "$noReason")
        a.answerReceivedEcf(rec.id, false, "Los precios no coinciden con la cotización")
        val answered = cloudRepo.db.ecfReceivedQueries.byId(rec.id).executeAsOne()
        assertEquals("REJECTED", answered.status); assertEquals("PENDING", answered.answerState)
        xsd("acecf.xsd", answered.answerXml)
        assertTrue(com.vitrinapos.fiscal.XmlSigner.verify(answered.answerXml))
        assertTrue(runCatching { a.answerReceivedEcf(rec.id, true, "") }.exceptionOrNull()?.message?.contains("Ya respondiste") == true)
        // La nube la envía a la DGII y al suplidor (en la dirección del directorio de la DGII).
        assertEquals(1, cloudRepo.fiscal.sendPending())
        assertEquals(1, dgii.approvals.size)
        assertEquals("101010632E310000004521.xml", dgii.delivered.single().first)
        ca.pull()
        assertEquals("SENT", a.db.ecfReceivedQueries.byId(rec.id).executeAsOne().answerState)

        // Al revés: este negocio le factura a TecnoImport (E31) y TecnoImport la rechaza en el servicio de aprobación comercial.
        a.saveFiscalRange(31, 1, 100, System.currentTimeMillis() + 300L * 86_400_000L)
        a.openCashSession(0)
        val pid = a.saveProduct(ProductDraft(null, "Funda", "F-1", null, null, 10000, 30000, 5.0, 1.0, "und", true, true, null, ""))
        ca.pull()
        val sale = a.recordSale(listOf(CartLine.of(a.productById(pid)!!, 1.0)), null, 0, PaymentMethods.CASH, 100000, null,
            com.vitrinapos.data.FiscalChoice(31, "131880600", "TECNOIMPORT SRL"))
        val mine = cloudRepo.ecfForSale(sale).single()
        val info = com.vitrinapos.fiscal.Receptor.readEcf(mine.xml)!!
        val acecf = supplier.sign(com.vitrinapos.fiscal.Receptor.acecf("101010632", mine.encf, info.issuedOn, info.totalText, "131880600", false, "Falta la orden de compra", System.currentTimeMillis())).xml
        xsd("acecf.xsd", acecf)
        assertEquals(401, http.postXml("$base/fe/aprobacioncomercial/api/ecf", "a.xml", acecf, emptyMap()).first)
        // Solo el comprador puede rechazarla: firmada por otro (aunque sepa el RNC), con un auto-firmado o diciendo ser otro comprador, no.
        fun acecfBy(signer: com.vitrinapos.fiscal.FiscalCertificate, buyer: String) = signer.sign(com.vitrinapos.fiscal.Receptor.acecf(
            "101010632", mine.encf, info.issuedOn, info.totalText, buyer, false, "Falsa", System.currentTimeMillis())).xml
        assertEquals(400, http.postXml("$base/fe/aprobacioncomercial/api/ecf", "a.xml", acecfBy(stranger, "131880600"), auth).first)
        assertEquals(400, http.postXml("$base/fe/aprobacioncomercial/api/ecf", "a.xml", acecfBy(selfSigned, "131880600"), auth).first)
        assertEquals(400, http.postXml("$base/fe/aprobacioncomercial/api/ecf", "a.xml", acecfBy(stranger, "00100000001"), auth).first)
        assertEquals("", cloudRepo.ecfForSale(sale).single().buyerApproval, "ninguna de esas se aplicó")
        assertEquals(200, http.postXml("$base/fe/aprobacioncomercial/api/ecf", "131880600${mine.encf}.xml", acecf, auth).first)
        val unknown = supplier.sign(com.vitrinapos.fiscal.Receptor.acecf("101010632", "E310000009999", info.issuedOn, info.totalText, "131880600", true, "", System.currentTimeMillis())).xml
        assertEquals(400, http.postXml("$base/fe/aprobacioncomercial/api/ecf", "a.xml", unknown, auth).first)
        ca.pull()
        val doc = a.ecfForSale(sale).single()
        assertEquals("REJECTED", doc.buyerApproval); assertEquals("Falta la orden de compra", doc.buyerApprovalNote)

        // Otro negocio no puede usar el mismo RNC.
        val creds2 = CloudClient.signup(url, SignupRequest("otro@tienda.com", "Mostrador2026", "Ana", "Otra", "PHONES", "4321", "PC", "Windows"))
        val (b, cb) = device(creds2)
        cb.pull()
        b.currentUser.value = b.db.appUserQueries.selectAll().executeAsList().single()
        assertTrue(cb.loginUser(b.currentUser.value!!.id, "4321"))
        val clash = runCatching { b.updateSettings { it.copy(fiscalRnc = "101010632") } }.exceptionOrNull()
        assertTrue(clash is HttpStatusException && clash.code == 409, "$clash")
    }

    // ---------------- Entrega al cliente (2.4c) ----------------

    @Test
    fun entregaAlCliente(): Unit = runBlocking {
        val dgii = FakeDgii()
        val customer = com.vitrinapos.fiscal.FiscalCertificate.load(java.io.ByteArrayInputStream(makeP12("CN=JUAN DIAZ, SERIALNUMBER=00100000001, C=DO")), certPw.toCharArray())
        dgii.ackSigner = { customer.sign(it).xml }
        server.tenants.onOpen = { _, r -> r.fiscal.http = dgii }
        val creds = CloudClient.signup(url, SignupRequest("ent@tienda.com", "Mostrador2026", "Bladimir", "Repuestos Sánchez", "PHONES", "1234", "Caja 1", "Android"))
        val (a, ca) = device(creds)
        ca.pull()
        a.currentUser.value = a.db.appUserQueries.selectAll().executeAsList().single()
        assertTrue(ca.loginUser(a.currentUser.value!!.id, "1234"))
        a.saveSettings(a.settings.value.copy(fiscalRnc = "101010632", fiscalName = "REPUESTOS SANCHEZ SRL", fiscalAddress = "Av. Duarte #45",
            taxRate = 18.0, pricesIncludeTax = true, fiscalBlockSize = 20, fiscalEnabled = true))
        ca.uploadCertificate(p12, certPw)
        val exp = System.currentTimeMillis() + 300L * 86_400_000L
        a.saveFiscalRange(31, 1, 100, exp); a.saveFiscalRange(32, 1, 100, exp)
        a.openCashSession(0)
        val pid = a.saveProduct(ProductDraft(null, "Funda", "F-1", null, null, 10000, 30000, 50.0, 1.0, "und", true, true, null, ""))
        ca.pull()
        val cloud = server.tenants.repo(creds.businessId)
        suspend fun sell(rnc: String?) = a.recordSale(listOf(CartLine.of(a.productById(pid)!!, 1.0)), null, 0, PaymentMethods.CASH, 100000, null,
            rnc?.let { com.vitrinapos.data.FiscalChoice(31, it, "CLIENTE SRL") } ?: com.vitrinapos.data.FiscalChoice(32))
        suspend fun doc(sale: Long) = cloud.ecfForSale(sale).single()

        // Cliente que es emisor electrónico: cuando la DGII la acepta, la nube se la entrega y guarda su acuse.
        val s1 = sell("131880600")
        cloud.fiscal.sendPending()                       // se envía a la DGII
        assertEquals("", doc(s1).deliveryState, "antes de que la DGII la acepte no se entrega")
        cloud.fiscal.sendPending(com.vitrinapos.data.Time.now() + 60_000) // la DGII la acepta y se entrega (las consultas se espacian)
        assertEquals(com.vitrinapos.data.EcfStatus.ACCEPTED, doc(s1).status)
        assertEquals("DELIVERED", doc(s1).deliveryState)
        assertEquals("", doc(s1).deliveryNote, "el acuse trae una firma válida")
        assertTrue(com.vitrinapos.fiscal.XmlSigner.verify(doc(s1).deliveryAck))
        assertEquals(listOf("101010632${doc(s1).encf}.xml"), dgii.deliveredEcf)

        // Cliente que no es emisor electrónico, y una factura de consumo sin RNC: no se entregan.
        val s2 = sell("131000000")
        val s3 = sell(null)
        cloud.fiscal.sendPending(); cloud.fiscal.sendPending(com.vitrinapos.data.Time.now() + 60_000)
        assertEquals("NOT_ELECTRONIC", doc(s2).deliveryState)
        assertEquals("", doc(s3).deliveryState)
        assertEquals(1, dgii.deliveredEcf.size)

        // El servicio del cliente está caído: se reintenta sola y, al final, queda "No se pudo entregar".
        dgii.receptionDown = true
        val s4 = sell("131880600")
        cloud.fiscal.sendPending(); cloud.fiscal.sendPending(com.vitrinapos.data.Time.now() + 60_000)
        assertEquals("PENDING", doc(s4).deliveryState)
        repeat(com.vitrinapos.data.Fiscal.MAX_DELIVERY_ATTEMPTS) { cloud.fiscal.sendPending() }
        assertEquals("ERROR", doc(s4).deliveryState)
        assertTrue(doc(s4).deliveryNote.contains("No se pudo entregar"), doc(s4).deliveryNote)
        // "Reintentar" desde el equipo, ya con el servicio arriba.
        dgii.receptionDown = false
        ca.pull()
        ca.retryDelivery(a.ecfForSale(s4).single().id)
        cloud.fiscal.sendPending()
        assertEquals("DELIVERED", doc(s4).deliveryState)
        ca.pull()
        assertEquals("DELIVERED", a.ecfForSale(s1).single().deliveryState, "el equipo ve la entrega")
        assertEquals("NOT_ELECTRONIC", a.ecfForSale(s2).single().deliveryState)
    }
}
