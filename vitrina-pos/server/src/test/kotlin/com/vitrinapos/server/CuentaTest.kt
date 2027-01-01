package com.vitrinapos.server

import com.vitrinapos.data.CartLine
import com.vitrinapos.data.Hr
import com.vitrinapos.data.Op
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.Roles
import com.vitrinapos.net.DeviceCredentials
import com.vitrinapos.net.ErrorBody
import com.vitrinapos.net.ErrorCodes
import com.vitrinapos.net.LoginDevice
import com.vitrinapos.net.LoginDevicesRequest
import com.vitrinapos.net.LoginRequest
import com.vitrinapos.net.RemoveLoginDeviceRequest
import com.vitrinapos.net.SignupRequest
import com.vitrinapos.net.TokenRequest
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import io.ktor.utils.io.toByteArray
import kotlinx.serialization.json.Json
import java.nio.file.Files
import java.sql.DriverManager
import java.util.zip.ZipInputStream
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * "Mi cuenta" en la página (maqueta aprobada): entrar con el correo de la app, la sesión con cookie, que cada cosa sea
 * solo del dueño de ese negocio, quitar equipos y accesos, datos para los recibos, exportar, pagos y recibos, el
 * registro con un correo que ya tiene cuenta y "Quitar un equipo" al entrar en la app (/v1/sesion/equipos).
 */
class CuentaTest {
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

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; explicitNulls = false }

    private fun ApplicationTestBuilder.api(): HttpClient {
        application { vitrinaApi(server) }
        return createClient { followRedirects = false; install(ContentNegotiation) { json(json) } }
    }

    private var ipN = 1
    /** Cada prueba "desde otra dirección" para no gastar el límite de intentos por minuto sin querer. */
    private fun ip() = "10.9.0.${ipN++}"

    private suspend inline fun <reified T> HttpClient.postJson(path: String, body: T, cookie: String? = null, mark: Boolean = true, ip: String = "10.8.0.1"): HttpResponse =
        post(path) {
            contentType(ContentType.Application.Json); setBody(body); header("X-Forwarded-For", ip)
            if (mark) header(CuentaSesion.HEADER, "1")
            cookie?.let { header(HttpHeaders.Cookie, "${CuentaSesion.COOKIE}=$it") }
        }

    private suspend fun HttpClient.getC(path: String, cookie: String?): HttpResponse = get(path) { cookie?.let { header(HttpHeaders.Cookie, "${CuentaSesion.COOKIE}=$it") } }

    private fun HttpResponse.cookie(): String? = headers.getAll(HttpHeaders.SetCookie).orEmpty()
        .firstOrNull { it.startsWith(CuentaSesion.COOKIE + "=") }?.substringAfter("=")?.substringBefore(";")?.takeIf { it.isNotBlank() }

    private suspend fun signup(email: String, business: String = "Spa Armonía", type: String = "SPA"): DeviceCredentials =
        server.signup(SignupRequest(email, "Mostrador2026", "Daniela Moronta", business, type, "1234", "DESKTOP-IHV6BPR", "Windows"))!!

    private suspend fun HttpClient.entrar(email: String, password: String = "Mostrador2026", ip: String = ip()): HttpResponse =
        postJson("/cuenta/api/entrar", CuentaEntrar(email, password), ip = ip)

    /** "Confirma que eres tú" (lo delicado pide la contraseña otra vez; vale 10 minutos en esa sesión). */
    private suspend fun HttpClient.confirmar(cookie: String, password: String = "Mostrador2026") {
        val r = postJson("/cuenta/api/confirmar", CuentaConfirmar(password), cookie, ip = ip())
        assertEquals(HttpStatusCode.OK, r.status, r.bodyAsText())
    }

    @Test
    fun entrarYLaSesion() = testApplication {
        val c = api()
        val creds = signup("morontad01@correo.com")
        // La página se sirve con su política de seguridad.
        val page = c.get("/cuenta")
        assertEquals(HttpStatusCode.OK, page.status)
        assertTrue(page.bodyAsText().contains("Entra a tu cuenta"))
        assertTrue(page.headers["Content-Security-Policy"].orEmpty().contains("frame-ancestors 'none'"))

        // Bien: cookie HttpOnly, SameSite=Strict, solo para /cuenta (y sin Secure en esta máquina).
        val ok = c.entrar("MorontaD01@correo.com")
        assertEquals(HttpStatusCode.OK, ok.status, ok.bodyAsText())
        val set = ok.headers[HttpHeaders.SetCookie].orEmpty()
        assertTrue("HttpOnly" in set && "SameSite=Strict" in set && "Path=/cuenta" in set, set)
        val me: CuentaYo = ok.body()
        assertEquals("Spa Armonía", me.businesses.single().name)
        assertEquals("SA", me.businesses.single().initials)
        val cookie = assertNotNull(ok.cookie())
        assertFalse(cookie.contains("Mostrador2026"))
        // La ficha de Mi cuenta no sirve como ficha de dueño ni de equipo en /v1.
        assertEquals(HttpStatusCode.Unauthorized, c.get("/v1/cobro") { header("Authorization", "Bearer $cookie") }.status)
        // Con la cookie se renueva en cada pedido.
        val yo = c.getC("/cuenta/api/yo", cookie)
        assertEquals(HttpStatusCode.OK, yo.status)
        assertNotNull(yo.cookie())

        // Mal: el mismo mensaje exista o no el correo.
        val bad = c.entrar("morontad01@correo.com", "Otra2026")
        assertEquals(HttpStatusCode.Unauthorized, bad.status)
        assertEquals("Correo o contraseña incorrectos", bad.body<ErrorBody>().error)
        assertEquals("Correo o contraseña incorrectos", c.entrar("nadie@correo.com").body<ErrorBody>().error)

        // Sin cookie, o con una inventada, no deja.
        assertEquals(HttpStatusCode.Unauthorized, c.getC("/cuenta/api/yo", null).status)
        assertEquals(HttpStatusCode.Unauthorized, c.getC("/cuenta/api/negocio/${creds.businessId}/resumen", null).status)
        assertEquals(HttpStatusCode.Unauthorized, c.getC("/cuenta/api/yo", cookie.dropLast(3) + "abc").status)
        // Una ficha de otro tipo firmada con el mismo secreto tampoco.
        val owner = Secure.sign(server.config.tokenSecret, Claims("dueño", creds.businessId, account = 1, exp = System.currentTimeMillis() + 60_000))
        assertEquals(HttpStatusCode.Unauthorized, c.getC("/cuenta/api/yo", owner).status)
        // Vencida (más de 12 horas desde que entró), aunque esté bien firmada.
        val row = CuentaDatos(server).account(me.let { server.control.accountByEmail(it.email)!!.first.id })!!
        val old = System.currentTimeMillis() - CuentaSesion.MAX - 60_000
        val stale = Secure.sign(server.config.tokenSecret, Claims("cuenta", 0, device = "${row.gen}.$old.${CuentaSesion.print(row.hash)}.sid", account = row.id, exp = System.currentTimeMillis() + 60_000))
        assertEquals(HttpStatusCode.Unauthorized, c.getC("/cuenta/api/yo", stale).status)

        // Un POST sin la cabecera propia (lo que mandaría otra página) no deja, aunque traiga la cookie.
        val noHeader = c.postJson("/cuenta/api/salir-todos", mapOf("x" to "y"), cookie, mark = false)
        assertEquals(HttpStatusCode.Forbidden, noHeader.status)
        // Tampoco desde otro sitio (Origin distinto).
        val otherSite = c.post("/cuenta/api/salir-todos") { header(CuentaSesion.HEADER, "1"); header("Origin", "https://malo.com"); header(HttpHeaders.Cookie, "${CuentaSesion.COOKIE}=$cookie") }
        assertEquals(HttpStatusCode.Forbidden, otherSite.status)
        assertEquals(HttpStatusCode.Forbidden, c.postJson("/cuenta/api/entrar", CuentaEntrar("morontad01@correo.com", "Mostrador2026"), mark = false, ip = ip()).status)

        // Cambiar la contraseña: pide la actual; las otras sesiones se cierran y esta sigue.
        val second = assertNotNull(c.entrar("morontad01@correo.com").cookie())
        assertEquals(HttpStatusCode.BadRequest, c.postJson("/cuenta/api/contrasena", CuentaClave("Mala2026", "Nueva2027ya"), cookie).status)
        val changed = c.postJson("/cuenta/api/contrasena", CuentaClave("Mostrador2026", "Nueva2027ya"), cookie)
        assertEquals(HttpStatusCode.OK, changed.status, changed.bodyAsText())
        val renewed = assertNotNull(changed.cookie())
        assertEquals(HttpStatusCode.Unauthorized, c.getC("/cuenta/api/yo", second).status, "la otra sesión se cerró")
        assertEquals(HttpStatusCode.OK, c.getC("/cuenta/api/yo", renewed).status)
        server.checkOwner("morontad01@correo.com", "Nueva2027ya")
        // Si la contraseña se cambia en la app (o con el código del correo), la sesión web también se cierra.
        val acc = server.control.accountByEmail("morontad01@correo.com")!!.first
        server.control.setPassword(acc.id, Secure.hashPassword("Otra2028x"), false)
        assertEquals(HttpStatusCode.Unauthorized, c.getC("/cuenta/api/yo", renewed).status)

        // "Cerrar Mi cuenta en todos los navegadores".
        val a = assertNotNull(c.entrar("morontad01@correo.com", "Otra2028x").cookie())
        val b = assertNotNull(c.entrar("morontad01@correo.com", "Otra2028x").cookie())
        assertEquals(HttpStatusCode.OK, c.postJson("/cuenta/api/salir-todos", mapOf("x" to "y"), a).status)
        assertEquals(HttpStatusCode.Unauthorized, c.getC("/cuenta/api/yo", a).status)
        assertEquals(HttpStatusCode.Unauthorized, c.getC("/cuenta/api/yo", b).status)
        assertEquals(HttpStatusCode.OK, c.getC("/cuenta/api/yo", assertNotNull(c.entrar("morontad01@correo.com", "Otra2028x").cookie())).status)
    }

    @Test
    fun bloqueoPorIntentosYCuentaDeEmpleado() = testApplication {
        val c = api()
        signup("dueno@correo.com")
        // 5 intentos malos seguidos: la cuenta se bloquea 15 minutos (aunque después ponga la buena).
        repeat(5) { assertEquals(HttpStatusCode.Unauthorized, c.entrar("dueno@correo.com", "Mala2026").status) }
        val locked = c.entrar("dueno@correo.com")
        assertEquals(HttpStatusCode.Locked, locked.status)
        assertTrue(locked.body<ErrorBody>().error.contains("15 minutos"))
        // Y desde una misma dirección, más de 10 por minuto: espera.
        val one = "10.7.7.7"
        repeat(10) { c.entrar("otro@correo.com", "x", ip = one) }
        assertEquals(HttpStatusCode.TooManyRequests, c.entrar("otro@correo.com", "x", ip = one).status)

        // Un empleado con su correo (no es dueño de ningún negocio): no entra a Mi cuenta.
        server.control.createMemberAccount("ana@correo.com", Secure.hashPassword("Mostrador2026"), "Ana Rosario")
        val emp = c.entrar("ana@correo.com")
        assertEquals(HttpStatusCode.Forbidden, emp.status)
        assertEquals("Esta cuenta no administra ningún negocio: para vender, usa la app", emp.body<ErrorBody>().error)
        assertNull(emp.cookie())
    }

    @Test
    fun soloSusNegocios() = testApplication {
        val c = api()
        val mine = signup("uno@correo.com", "Colmado Uno", "COLMADO")
        val other = signup("dos@correo.com", "Farmacia Dos", "PHARMACY")
        val cookie = assertNotNull(c.entrar("uno@correo.com").cookie())
        assertEquals(HttpStatusCode.OK, c.getC("/cuenta/api/negocio/${mine.businessId}/resumen", cookie).status)
        // Adivinar el número de otro negocio no sirve: como si no existiera.
        for (p in listOf("resumen", "cobro", "planes", "pagos", "equipos", "usuarios", "facturacion", "conteos"))
            assertEquals(HttpStatusCode.NotFound, c.getC("/cuenta/api/negocio/${other.businessId}/$p", cookie).status, p)
        assertEquals(HttpStatusCode.NotFound, c.postJson("/cuenta/api/negocio/${other.businessId}/equipos/quitar", CuentaQuitarEquipo(other.deviceId), cookie).status)
        assertEquals(HttpStatusCode.NotFound, c.postJson("/cuenta/api/negocio/${other.businessId}/pagar", com.vitrinapos.net.PlanPayRequest(1, "tarjeta"), cookie).status)
        assertFalse(server.control.devices(other.businessId).single().revoked)
        // Un equipo de otro negocio por el negocio propio, tampoco.
        assertEquals(HttpStatusCode.NotFound, c.postJson("/cuenta/api/negocio/${mine.businessId}/equipos/quitar", CuentaQuitarEquipo(other.deviceId), cookie).status)
        assertFalse(server.control.devices(other.businessId).single().revoked)
        assertEquals(HttpStatusCode.Found, c.getC("/cuenta/exportar/${mine.businessId}", null).status, "sin sesión, a entrar")
        assertEquals(HttpStatusCode.NotFound, c.getC("/cuenta/exportar/${other.businessId}", cookie).status)

        // Una cuenta con dos negocios ve los dos y cambia entre ellos.
        val acc = server.control.accountByEmail("uno@correo.com")!!.first
        server.newBusiness(com.vitrinapos.net.NewBusinessRequest("uno@correo.com", "Mostrador2026", "Ferretería Ñandú", "HARDWARE", "Daniela", "1234", "PC 2", "Windows"))
        val me: CuentaYo = c.getC("/cuenta/api/yo", cookie).body()
        assertEquals(listOf("Colmado Uno", "Ferretería Ñandú"), me.businesses.map { it.name })
        assertEquals(2, server.control.businessesOf(acc.id).size)
        val r: CuentaResumen = c.getC("/cuenta/api/negocio/${me.businesses[1].id}/resumen", cookie).body()
        assertEquals("Ferretería Ñandú", r.business.name)
        assertEquals("PC 2", r.devices.single().name)
    }

    /** Lo que muestran las tarjetas nuevas (maquetas A–H): usuarios, equipos, Mis negocios, Exportar, Pagos y Primeros pasos. */
    @Test
    fun datosDeLasTarjetasNuevas() = testApplication {
        val c = api()
        val creds = signup("tarjetas@correo.com", "Daniel Comunicaciones", "PHONES")
        val biz = creds.businessId
        val repo = server.tenants.repo(biz)
        server.latestSeen = "1.116.0"
        server.control.setPlanLimits(server.control.subscription(biz)!!.planId, 5, 10, 1)
        server.control.touchDevice(creds.deviceId, "1.113.0")
        val ana = repo.saveUser(null, "Ana Pérez", "5678", Roles.SELLER, true)
        repo.applyLocal(Op.SetUserProfile(ana, phone = "829-555-0177", cedula = "001-7654321-0", jobTitle = "Cajera"))
        val luis = repo.saveUser(null, "Luis Gómez", "2468", Roles.TECH, true)
        val inv = server.control.invite(biz, luis, "luis@correo.com")
        server.control.activateMember(inv, server.control.createMemberAccount("luis@correo.com", Secure.hashPassword("Mostrador2026"), "Luis Gómez"))
        val pedro = repo.saveUser(null, "Pedro Rosario", "1357", Roles.SELLER, true)
        repo.applyLocal(Op.SetUserActive(pedro, false, "Dueño"), "Dueño", "Nube")
        val cel = server.registerDevice(biz, "Celular de Ana", "Android", false, memberUser = ana)
        // Dos ventas de Ana y una anulada que no cuenta; un cliente.
        repeat(3) { i -> repo.applyLocal(Op.SaveProduct(ProductDraft(null, "Cargador $i", "C$i", null, null, 10_000, 25_000, 9.0, 0.0, "und", true, true, null, ""), "Dueño")) }
        repo.applyLocal(Op.SaveClient(null, "José Núñez", "809-555-0101", "", "", "", ""))
        val p = repo.db.productQueries.selectActive().executeAsList().first()
        repo.applyLocal(Op.OpenCash(100_000, "x", "Caja"))
        val now = System.currentTimeMillis()
        repeat(2) { repo.applyLocal(Op.RecordSale(listOf(CartLine.of(p, 1.0)), null, "Consumidor final", 0, PaymentMethods.CASH, 25_000, null, "x", ana, "Ana Pérez", now)) }
        val cookie = assertNotNull(c.entrar("tarjetas@correo.com").cookie())

        val raw = c.getC("/cuenta/api/negocio/$biz/usuarios", cookie).bodyAsText()
        assertFalse(raw.contains("001-7654321-0") || raw.contains("pinHash") || raw.contains("salary"), "nada de cédula, PIN ni salario")
        val users = json.decodeFromString<List<CuentaUsuario>>(raw)
        users.first().let { assertTrue(it.owner); assertEquals("dueño", it.access); assertEquals("tarjetas@correo.com", it.email) }
        users.first { it.id == ana }.let { assertEquals("pin", it.access); assertEquals("829-555-0177", it.phone); assertEquals("Cajera", it.jobTitle); assertEquals(2, it.salesMonth); assertNotNull(it.lastSale); assertTrue(it.since > 0) }
        users.first { it.id == luis }.let { assertEquals("correo", it.access); assertEquals("luis@correo.com", it.email); assertNull(it.lastSale) }
        users.first { it.id == pedro }.let { assertFalse(it.active); assertFalse(it.entersApp); assertFalse(it.canRemove); assertEquals("sin-acceso", it.access); assertNotNull(it.offSince) }
        assertEquals(pedro, users.last().id, "los que no tienen acceso, al final")

        val devs: List<CuentaEquipo> = c.getC("/cuenta/api/negocio/$biz/equipos", cookie).body()
        assertTrue(devs.first { it.id == creds.deviceId }.outdated, "1.113.0 es más vieja que 1.116.0")
        devs.first { it.id == cel.deviceId }.let { assertTrue(it.personal); assertEquals("Ana Pérez", it.user); assertFalse(it.outdated) }

        assertEquals(CuentaConteos(3, 1, 2), c.getC("/cuenta/api/negocio/$biz/conteos", cookie).body<CuentaConteos>())

        var r: CuentaResumen = c.getC("/cuenta/api/negocio/$biz/resumen", cookie).body()
        assertFalse(r.billingDone)
        c.postJson("/cuenta/api/negocio/$biz/facturacion", CuentaFacturas("Daniel Comunicaciones SRL", ""), cookie)
        r = c.getC("/cuenta/api/negocio/$biz/resumen", cookie).body()
        assertTrue(r.billingDone)
        val plan = server.control.subscription(biz)!!.planId
        server.billing.approve(server.control.addPayment(biz, plan, 1, 100_000, "paypal", "", ""))
        val pays: CuentaPagos = c.getC("/cuenta/api/negocio/$biz/pagos", cookie).body()
        assertEquals(server.control.plan(plan)!!.name, pays.planNames[plan])
        assertNotNull(pays.paidUntil)
        assertEquals(server.control.plan(plan)!!.name, c.getC("/cuenta/api/negocio/$biz/resumen", cookie).body<CuentaResumen>().lastPaymentPlan)

        val cards: List<CuentaNegocioDatos> = c.getC("/cuenta/api/negocios", cookie).body()
        cards.single().let { assertEquals(biz, it.id); assertEquals(2, it.devices); assertEquals(50_000, it.sales30); assertEquals(3, it.users); assertEquals("Celulares y accesorios", it.typeName) }

        // Otra cuenta: no ve nada de este negocio (como si no existiera) y en Mis negocios solo sale el suyo.
        val other = signup("ajena@correo.com", "Otra Tienda", "COLMADO")
        val cookie2 = assertNotNull(c.entrar("ajena@correo.com").cookie())
        for (x in listOf("usuarios", "equipos", "conteos", "pagos", "resumen")) assertEquals(HttpStatusCode.NotFound, c.getC("/cuenta/api/negocio/$biz/$x", cookie2).status, x)
        assertEquals(listOf(other.businessId), c.getC("/cuenta/api/negocios", cookie2).body<List<CuentaNegocioDatos>>().map { it.id })
        assertEquals(HttpStatusCode.Unauthorized, c.getC("/cuenta/api/negocios", null).status)
    }

    @Test
    fun quitarEquipoLiberaElLugar() = testApplication {
        val c = api()
        val creds = signup("eq@correo.com")
        val biz = creds.businessId
        val plan = server.control.subscription(biz)!!.planId
        server.control.setPlanLimits(plan, 2, 5, 1)
        server.registerDevice(biz, "Celular Ana", "Android", false)
        // Lleno: un equipo más da el error del límite con su código (la app lo reconoce sin leer el texto).
        val full = c.postJson("/v1/sesion/equipo", LoginRequest("eq@correo.com", "Mostrador2026", "Caja nueva", "Windows"), ip = ip())
        assertEquals(HttpStatusCode.Forbidden, full.status)
        val err: ErrorBody = full.body()
        assertEquals(ErrorCodes.DEVICE_LIMIT, err.code)
        assertTrue(err.error.startsWith("Tu plan permite 2 equipos"))

        val cookie = assertNotNull(c.entrar("eq@correo.com").cookie())
        val r: CuentaResumen = c.getC("/cuenta/api/negocio/$biz/resumen", cookie).body()
        assertEquals(2, r.devices.size); assertEquals(2, r.maxDevices)
        assertEquals("Windows", r.devices.first().platform)
        // Lo delicado pide "Confirma que eres tú" primero.
        assertEquals(CuentaSesion.NEED_CONFIRM, c.postJson("/cuenta/api/negocio/$biz/equipos/quitar", CuentaQuitarEquipo(creds.deviceId), cookie).status)
        c.confirmar(cookie)
        val removed = c.postJson("/cuenta/api/negocio/$biz/equipos/quitar", CuentaQuitarEquipo(creds.deviceId), cookie)
        assertEquals(HttpStatusCode.OK, removed.status, removed.bodyAsText())
        assertEquals(listOf("Celular Ana"), removed.body<List<CuentaEquipo>>().map { it.name })
        // Dos clics: el segundo no es un error ni se anota otra vez.
        assertEquals(HttpStatusCode.OK, c.postJson("/cuenta/api/negocio/$biz/equipos/quitar", CuentaQuitarEquipo(creds.deviceId), cookie).status)
        val repo = server.tenants.repo(biz)
        val log = repo.db.auditQueries.between(0, Long.MAX_VALUE).executeAsList().filter { it.action == "Quitado desde Mi cuenta" }
        assertEquals(1, log.size); assertEquals("DESKTOP-IHV6BPR", log.single().detail); assertEquals("Mi cuenta", log.single().device)
        // El equipo quitado ya no entra y el lugar quedó libre.
        assertEquals(HttpStatusCode.Unauthorized, c.postJson("/v1/sesion/ficha", TokenRequest(creds.deviceId, creds.deviceSecret)).status)
        assertEquals(HttpStatusCode.OK, c.postJson("/v1/sesion/equipo", LoginRequest("eq@correo.com", "Mostrador2026", "Caja nueva", "Windows"), ip = ip()).status)
    }

    @Test
    fun quitarEquipoAlEntrarEnLaApp() = testApplication {
        val c = api()
        val creds = signup("app@correo.com")
        val biz = creds.businessId
        server.control.setPlanLimits(server.control.subscription(biz)!!.planId, 1, 5, 1)
        server.control.touchDevice(creds.deviceId, "1.111.1")
        // La lista: con el correo y la contraseña ya escritos. Con una contraseña mala, no.
        assertEquals(HttpStatusCode.Unauthorized, c.postJson("/v1/sesion/equipos", LoginDevicesRequest("app@correo.com", "Mala2026", biz), ip = ip()).status)
        val list = c.postJson("/v1/sesion/equipos", LoginDevicesRequest("app@correo.com", "Mostrador2026", biz), ip = ip())
        assertEquals(HttpStatusCode.OK, list.status, list.bodyAsText())
        val d = list.body<List<LoginDevice>>().single()
        assertEquals("DESKTOP-IHV6BPR", d.name); assertEquals("1.111.1", d.version); assertEquals("Windows", d.platform)
        // Un empleado con su correo no puede quitar equipos del negocio.
        val repo = server.tenants.repo(biz)
        val ana = repo.saveUser(null, "Ana Rosario", "5678", Roles.SELLER, true)
        val inv = server.control.invite(biz, ana, "ana@correo.com")
        val accId = server.control.createMemberAccount("ana@correo.com", Secure.hashPassword("Mostrador2026"), "Ana Rosario")
        server.control.activateMember(inv, accId)
        val emp = c.postJson("/v1/sesion/equipos", LoginDevicesRequest("ana@correo.com", "Mostrador2026", biz), ip = ip())
        assertEquals(HttpStatusCode.Forbidden, emp.status)
        assertEquals("Pídele al dueño del negocio que quite uno", emp.body<ErrorBody>().error)
        assertEquals(HttpStatusCode.Forbidden, c.postJson("/v1/sesion/equipos/quitar", RemoveLoginDeviceRequest("ana@correo.com", "Mostrador2026", biz, d.id, "Celular Ana"), ip = ip()).status)
        // De otro negocio (otra cuenta), tampoco.
        signup("otra@correo.com", "Otro", "COLMADO")
        assertEquals(HttpStatusCode.Forbidden, c.postJson("/v1/sesion/equipos", LoginDevicesRequest("otra@correo.com", "Mostrador2026", biz), ip = ip()).status)
        assertFalse(server.control.devices(biz).single().revoked)
        // El dueño lo quita y entra en el equipo nuevo.
        val q = c.postJson("/v1/sesion/equipos/quitar", RemoveLoginDeviceRequest("app@correo.com", "Mostrador2026", biz, d.id, "Laptop nueva"), ip = ip())
        assertEquals(HttpStatusCode.OK, q.status, q.bodyAsText())
        assertTrue(repo.db.auditQueries.between(0, Long.MAX_VALUE).executeAsList().any { it.action == "Quitó un equipo para entrar en otro" && it.detail == "DESKTOP-IHV6BPR → Laptop nueva" })
        assertEquals(HttpStatusCode.OK, c.postJson("/v1/sesion/equipo", LoginRequest("app@correo.com", "Mostrador2026", "Laptop nueva", "Windows", biz), ip = ip()).status)
        // "Cerrar sesión de la cuenta" en el equipo sigue igual (la misma función).
        assertEquals(1, server.control.activeDeviceCount(biz))
    }

    @Test
    fun quitarAccesoNuncaAlDuenoNiAlUltimoAdministrador() = testApplication {
        val c = api()
        val creds = signup("us@correo.com")
        val biz = creds.businessId
        val repo = server.tenants.repo(biz)
        val owner = repo.db.appUserQueries.selectAll().executeAsList().single()
        val ana = repo.saveUser(null, "Ana Rosario", "5678", Roles.SELLER, true)
        val luis = repo.saveUser(null, "Luis Peña", "2468", Roles.ADMIN, true)
        val cookie = assertNotNull(c.entrar("us@correo.com").cookie())
        val list: List<CuentaUsuario> = c.getC("/cuenta/api/negocio/$biz/usuarios", cookie).body()
        assertEquals("Daniela Moronta", list.first().name)
        assertTrue(list.first().owner && !list.first().canRemove && list.first().role == "Dueño")
        assertTrue(list.first { it.id == ana }.canRemove)
        // El dueño, nunca.
        assertEquals(HttpStatusCode.Forbidden, c.postJson("/cuenta/api/negocio/$biz/usuarios/quitar", CuentaQuitarUsuario(owner.id), cookie).status)
        // Ana: queda desactivada (con la operación de la app) y anotado en la actividad.
        c.confirmar(cookie)
        val ok = c.postJson("/cuenta/api/negocio/$biz/usuarios/quitar", CuentaQuitarUsuario(ana), cookie)
        assertEquals(HttpStatusCode.OK, ok.status, ok.bodyAsText())
        assertFalse(Hr.canEnter(repo.db.appUserQueries.selectById(ana).executeAsOne()))
        // Sigue en la lista, sin acceso (como en la maqueta): no se le puede volver a quitar y se activa en la app.
        ok.body<List<CuentaUsuario>>().first { it.id == ana }.let { assertFalse(it.active); assertFalse(it.canRemove); assertEquals("sin-acceso", it.access); assertNotNull(it.offSince) }
        val ev = repo.db.auditQueries.between(0, Long.MAX_VALUE).executeAsList().first { it.action == "Desactivó un usuario" }
        assertTrue(ev.detail.contains("Ana Rosario")); assertEquals("Mi cuenta", ev.device)
        assertEquals(HttpStatusCode.NotFound, c.postJson("/cuenta/api/negocio/$biz/usuarios/quitar", CuentaQuitarUsuario(ana), cookie).status)
        // Si el dueño ya no entra (lo desactivaron en la app), Luis es el único administrador: no se le quita.
        repo.applyLocal(Op.SetUserActive(owner.id, false, "Luis", luis))
        assertFalse(c.getC("/cuenta/api/negocio/$biz/usuarios", cookie).body<List<CuentaUsuario>>().first { it.id == luis }.canRemove)
        val last = c.postJson("/cuenta/api/negocio/$biz/usuarios/quitar", CuentaQuitarUsuario(luis), cookie)
        assertEquals(HttpStatusCode.UnprocessableEntity, last.status)
        assertTrue(last.body<ErrorBody>().error.contains("único administrador"))
        assertTrue(Hr.canEnter(repo.db.appUserQueries.selectById(luis).executeAsOne()))
    }

    @Test
    fun datosParaFacturasPagosYRecibos() = testApplication {
        val c = api()
        val creds = signup("fac@correo.com", "Café Ñoño & Cía")
        val biz = creds.businessId
        val cookie = assertNotNull(c.entrar("fac@correo.com").cookie())
        // RNC con el dígito verificador malo o de largo raro: no se guarda.
        val bad = c.postJson("/cuenta/api/negocio/$biz/facturacion", CuentaFacturas("Café Ñoño SRL", "130-00000-2"), cookie)
        assertEquals(HttpStatusCode.BadRequest, bad.status)
        assertEquals("El RNC no es válido: revisa los números", bad.body<ErrorBody>().error)
        assertEquals(HttpStatusCode.BadRequest, c.postJson("/cuenta/api/negocio/$biz/facturacion", CuentaFacturas("Café Ñoño SRL", "1234"), cookie).status)
        assertEquals(HttpStatusCode.BadRequest, c.postJson("/cuenta/api/negocio/$biz/facturacion", CuentaFacturas("", "131246796"), cookie).status, "con RNC hace falta el nombre")
        val good = c.postJson("/cuenta/api/negocio/$biz/facturacion", CuentaFacturas("  Café Ñoño   SRL ", "1-31-24679-6"), cookie)
        assertEquals(HttpStatusCode.OK, good.status, good.bodyAsText())
        assertEquals(CuentaFacturas("Café Ñoño SRL", "131246796"), good.body<CuentaFacturas>())
        assertEquals("131246796", c.getC("/cuenta/api/negocio/$biz/facturacion", cookie).body<CuentaFacturas>().rnc)

        // Pagos: uno aprobado (con recibo), uno por aprobar y uno rechazado.
        val plan = server.control.subscription(biz)!!.planId
        val paid = server.control.addPayment(biz, plan, 1, 100_000, "paypal", "", "")
        server.billing.approve(paid)
        val pend = server.control.addPayment(biz, plan, 1, 100_000, "transferencia", "88123", "x.jpg")
        val rej = server.control.addPayment(biz, plan, 3, 300_000, "transferencia", "88124", "y.jpg")
        server.billing.reject(rej, "El comprobante no se ve")
        val pays = c.getC("/cuenta/api/negocio/$biz/pagos", cookie).body<CuentaPagos>().payments
        assertEquals(setOf("aprobado", "pendiente", "rechazado"), pays.map { it.state }.toSet())
        val r: CuentaResumen = c.getC("/cuenta/api/negocio/$biz/resumen", cookie).body()
        assertEquals(paid, r.lastPayment?.id); assertEquals(1, r.pending)
        // El recibo imprimible con la razón social y el RNC.
        val rec = c.getC("/cuenta/recibo/$biz/$paid", cookie)
        assertEquals(HttpStatusCode.OK, rec.status)
        val html = rec.bodyAsText()
        assertTrue(html.contains("Café Ñoño SRL") && html.contains("RNC 1-31-24679-6") && html.contains("Imprimir / Guardar PDF") && html.contains("RD$ 1,000.00"), html)
        assertTrue(html.contains("Negocio: Café Ñoño &amp; Cía"), "el nombre con & va escapado")
        assertTrue(c.getC("/cuenta/recibo/$biz/$pend", cookie).bodyAsText().contains("por aprobar"))
        // El recibo de un pago de otro negocio no se ve.
        val other = signup("x@correo.com", "Otro", "COLMADO")
        val otherPay = server.control.addPayment(other.businessId, plan, 1, 100_000, "paypal", "", "")
        assertEquals(HttpStatusCode.NotFound, c.getC("/cuenta/recibo/$biz/$otherPay", cookie).status)
        // Dos clics al enviar el mismo comprobante: el segundo no crea otro pago.
        server.control.setSetting("cobro.cuentas", "Banco Popular · 812-345678-9")
        val img = java.util.Base64.getEncoder().encodeToString(ByteArray(5_000) { (it % 251).toByte() }.also { it[0] = 0xFF.toByte(); it[1] = 0xD8.toByte(); it[2] = 0xFF.toByte() })
        assertEquals(HttpStatusCode.OK, c.postJson("/cuenta/api/negocio/$biz/transferencia", com.vitrinapos.net.TransferRequest(12, "991", img), cookie).status)
        assertEquals(HttpStatusCode.Conflict, c.postJson("/cuenta/api/negocio/$biz/transferencia", com.vitrinapos.net.TransferRequest(12, "991", img), cookie).status)
        assertEquals(1, server.control.paymentsOf(biz, 50).count { it.months == 12 })
    }

    @Test
    fun exportarConDatos() = testApplication {
        val c = api()
        val creds = signup("exp@correo.com", "Bladi Tech Celular", "PHONES")
        val biz = creds.businessId
        val repo = server.tenants.repo(biz)
        // Más filas que una página (1,000) para que se lea por partes.
        repeat(1_205) { i -> repo.applyLocal(Op.SaveProduct(ProductDraft(null, if (i == 0) "Cargador tipo C <25W> & más" else "Producto $i", "C$i", null, null, 10_000, 25_050, 3.0, 0.0, "und", true, true, null, ""), "Dueño")) }
        repo.applyLocal(Op.SaveClient(null, "José Núñez", "809-555-0101", "", "001-1234567-8", "Calle 1", ""))
        val p = repo.db.productQueries.selectActive().executeAsList().first { it.name.startsWith("Cargador") }
        repo.applyLocal(Op.OpenCash(100_000, "x", "Caja"))
        repo.applyLocal(Op.RecordSale(listOf(CartLine.of(p, 2.0)), null, "Consumidor final", 0, PaymentMethods.CASH, 60_000, null, "x", 999, "Caja", System.currentTimeMillis()))
        val cookie = assertNotNull(c.entrar("exp@correo.com").cookie())
        assertEquals(CuentaSesion.NEED_CONFIRM, c.getC("/cuenta/exportar/$biz", cookie).status)
        c.confirmar(cookie)
        val r = c.getC("/cuenta/exportar/$biz", cookie)
        assertEquals(HttpStatusCode.OK, r.status, r.bodyAsText())
        assertTrue(r.headers[HttpHeaders.ContentDisposition].orEmpty().contains("vitrina-bladi-tech-celular-"))
        val files = HashMap<String, String>()
        ZipInputStream(r.bodyAsChannel().toByteArray().inputStream()).use { z -> while (true) { val e = z.nextEntry ?: break; files[e.name] = z.readBytes().toString(Charsets.UTF_8) } }
        assertTrue(files.keys.containsAll(listOf("[Content_Types].xml", "xl/workbook.xml", "xl/worksheets/sheet1.xml", "xl/worksheets/sheet2.xml", "xl/worksheets/sheet3.xml")))
        assertTrue(files["xl/workbook.xml"]!!.contains("""name="Productos"""") && files["xl/workbook.xml"]!!.contains("""name="Ventas""""))
        val prods = files["xl/worksheets/sheet1.xml"]!!
        assertEquals(1_206, Regex("<row ").findAll(prods).count(), "encabezado + todos los productos")
        assertTrue(prods.contains("Cargador tipo C &lt;25W&gt; &amp; más") && prods.contains("<v>250.5</v>"))
        assertTrue(files["xl/worksheets/sheet2.xml"]!!.contains("José Núñez"))
        val sales = files["xl/worksheets/sheet3.xml"]!!
        assertTrue(sales.contains("Consumidor final") && sales.contains("Hecha"), sales.take(2000))
        // Sale con Excel también lo que lee la app al importar (se abre como cualquier .xlsx).
        val rows = com.vitrinapos.data.Sheets.read("x.xlsx", rebuild(files))
        assertEquals("Código", rows.first().first())
    }

    /** Vuelve a armar el .xlsx con las mismas partes (para leerlo con el lector de la app). */
    private fun rebuild(files: Map<String, String>): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        java.util.zip.ZipOutputStream(out).use { z -> files.forEach { (n, t) -> z.putNextEntry(java.util.zip.ZipEntry(n)); z.write(t.toByteArray()); z.closeEntry() } }
        return out.toByteArray()
    }

    @Test
    fun registroConCorreoQueYaTieneCuenta() = testApplication {
        val c = api()
        signup("ya@correo.com")
        val before = server.control.allBusinesses().size
        val r = c.post("/sitio/registro") {
            contentType(ContentType.Application.Json); header("X-Forwarded-For", ip())
            setBody(WebSignup(name = "Daniela", business = "Otro Spa", type = "SPA", whatsapp = "809-555-0123", email = "Ya@Correo.com", password = "otraclave99", pin = "1234", accept = true, ms = 20_000))
        }
        assertEquals(HttpStatusCode.Conflict, r.status)
        val e: WebSignupError = r.body()
        assertEquals("Ya tienes cuenta: entra a Mi cuenta", e.error)
        assertEquals("email", e.field)
        assertEquals("/cuenta?correo=ya%40correo.com", e.login)
        assertEquals(before, server.control.allBusinesses().size, "no se crea otra")
        // La página tiene "Mi cuenta" arriba y la pregunta frecuente.
        val home = c.get("/sitio").bodyAsText()
        assertTrue(home.contains("""<a class="mc" href="/cuenta">Mi cuenta</a>""") && home.contains("¿Dónde pago, veo mis recibos o quito un equipo?"))
    }

    /** Cambiar de plan desde Mi cuenta: la misma lógica de la app (PlanChange). En la prueba gratis cambia ya y sin pagar. */
    @Test
    fun cambiarDePlanDesdeMiCuenta() = testApplication {
        val c = api()
        val creds = signup("cambio@correo.com")
        val cookie = c.entrar("cambio@correo.com").cookie()!!
        val view = c.getC("/cuenta/api/negocio/${creds.businessId}/cambio", cookie).body<com.vitrinapos.net.PlanChangeView>()
        assertTrue(view.plans.isNotEmpty() && view.plans.any { it.current }, "los planes de su tipo, con el suyo")
        val other = view.plans.first { !it.current && it.monthly > 0 }
        val r = c.postJson("/cuenta/api/negocio/${creds.businessId}/cambio", com.vitrinapos.net.PlanChangeRequest(other.id, 1), cookie)
        assertEquals(HttpStatusCode.OK, r.status, r.bodyAsText())
        assertTrue(r.body<com.vitrinapos.net.PlanChangeResult>().done)
        assertEquals(other.id, server.control.subscription(creds.businessId)!!.planId)
        // Otra cuenta no puede ver ni cambiar el plan de un negocio ajeno.
        signup("ajeno@correo.com", "Otro Spa")
        val cookie2 = c.entrar("ajeno@correo.com").cookie()!!
        assertEquals(HttpStatusCode.NotFound, c.getC("/cuenta/api/negocio/${creds.businessId}/cambio", cookie2).status)
        assertEquals(HttpStatusCode.NotFound, c.postJson("/cuenta/api/negocio/${creds.businessId}/cambio", com.vitrinapos.net.PlanChangeRequest(view.plans.first { it.current }.id, 1), cookie2).status)
        // Sin la cabecera de Mi cuenta (otra página que intenta mandar el formulario): no deja.
        assertEquals(HttpStatusCode.Forbidden, c.postJson("/cuenta/api/negocio/${creds.businessId}/cambio", com.vitrinapos.net.PlanChangeRequest(other.id, 1), cookie, mark = false).status)
    }
}
