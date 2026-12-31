package com.vitrinapos.server

import com.vitrinapos.AppInfo
import com.vitrinapos.data.Op
import com.vitrinapos.net.DeviceCredentials
import com.vitrinapos.net.Message
import com.vitrinapos.net.RenameRequest
import com.vitrinapos.net.SignupRequest
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.client.statement.readRawBytes
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import kotlinx.serialization.json.Json
import java.nio.file.Files
import java.sql.DriverManager
import java.time.ZonedDateTime
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Panel rediseñado: se instala como app (manifiesto y worker), Inicio, ficha, borrar y renombrar, módulos del servidor y actividad en palabras. */
class PanelTest {
    private val baseUrl = System.getenv("TEST_DATABASE_URL")!!
    private lateinit var dbName: String
    private lateinit var server: VitrinaServer
    private lateinit var url: String
    private val adminToken = "admin-" + Secure.token(16)

    @BeforeTest
    fun setUp() {
        dbName = "vt_" + Secure.digits(10)
        DriverManager.getConnection(baseUrl).use { it.createStatement().execute("CREATE DATABASE $dbName") }
        url = baseUrl.replace(Regex("/[A-Za-z0-9_]+\\?"), "/$dbName?")
        val cfg = Config(url, Files.createTempDirectory("negocios").toFile(), Secure.bytes(32), Secure.bytes(32), adminToken)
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

    private suspend inline fun <reified T> HttpClient.postJson(path: String, body: T, token: String? = null): HttpResponse =
        post(path) { contentType(ContentType.Application.Json); setBody(body); token?.let { header("Authorization", "Bearer $it") } }

    private suspend fun HttpClient.admin(path: String) = get("/admin/v1$path") { header("Authorization", "Bearer $adminToken") }

    private suspend fun HttpClient.signup(email: String, name: String, type: String = "PHONES"): DeviceCredentials =
        postJson("/v1/cuentas", SignupRequest(email, "Mostrador2026", "Dueño", name, type, "1234", "Caja 1", "Android")).body()

    @Test
    fun seInstalaComoAppYLaPaginaSigueProtegida() = testApplication {
        val c = api()
        val page = c.get("/panel")
        val csp = page.headers["Content-Security-Policy"]!!
        // CSP: solo scripts del propio servidor (sin inline), y ahora también el manifiesto y el worker.
        assertTrue("script-src 'self';" in csp && "unsafe-inline" !in csp.substringAfter("script-src").substringBefore(";"))
        assertTrue("manifest-src 'self'" in csp && "worker-src 'self'" in csp && "frame-ancestors 'none'" in csp)
        val html = page.bodyAsText()
        assertTrue("""<link rel="manifest" href="/panel/manifest.webmanifest">""" in html)
        assertTrue("/panel/app.js?v=${AppInfo.VERSION}" in html && "{{VERSION}}" !in html)
        assertFalse(Regex("<script(?![^>]*src=)").containsMatchIn(html), "sin scripts dentro de la página")

        val man = c.get("/panel/manifest.webmanifest")
        assertEquals("application/manifest+json", man.headers[HttpHeaders.ContentType]!!.substringBefore(";"))
        val m = Json.parseToJsonElement(man.bodyAsText()).toString()
        assertTrue("\"name\":\"Panel Vitrina\"" in m && "\"display\":\"standalone\"" in m && "\"purpose\":\"maskable\"" in m && "\"scope\":\"/panel/\"" in m)
        assertTrue("{{VERSION}}" !in m)

        val sw = c.get("/panel/sw.js")
        assertEquals("application/javascript", sw.headers[HttpHeaders.ContentType]!!.substringBefore(";"))
        assertEquals("no-store", sw.headers[HttpHeaders.CacheControl])
        assertEquals("/panel/", sw.headers["Service-Worker-Allowed"])
        val js = sw.bodyAsText()
        // La caché lleva la versión (así se ve lo nuevo después de actualizar) y nunca toca la API ni lo que lleva la clave.
        assertTrue("const VERSION = \"${AppInfo.VERSION}\"" in js)
        assertTrue("req.headers.has(\"Authorization\")" in js)
        assertTrue("/admin" !in js.substringAfter("const STATIC").substringBefore("\n"), "la lista de archivos guardados no incluye la API")

        for (icon in listOf("icon-192.png", "icon-512.png", "icon-maskable-512.png")) {
            val r = c.get("/panel/$icon")
            assertEquals(HttpStatusCode.OK, r.status)
            assertEquals("image/png", r.headers[HttpHeaders.ContentType])
            assertEquals(0x89.toByte(), r.readRawBytes()[0])
        }
        assertEquals("font/woff2", c.get("/panel/nunito-sans.woff2").headers[HttpHeaders.ContentType])
        assertEquals(HttpStatusCode.NotFound, c.get("/panel/otro.js").status)
        assertEquals(HttpStatusCode.NotFound, c.get("/panel/..%2Fsitio%2Fsitio.js").status)
    }

    @Test
    fun actividadEnPalabras() {
        val names = mapOf(6L to "Angel Comercial", 11L to "Supermercado Rondón", 5L to "Spa Armonía")
        val plans = mapOf("spa" to "Spa", "lavadero-pro" to "Lavadero Pro", "esencial" to "Esencial")
        fun r(action: String, detail: String) = PanelActivity.render(action, detail, 0, names, plans)
        val until = ZonedDateTime.of(2027, 1, 12, 10, 0, 0, 0, Tenants.ZONE).toInstant().toEpochMilli()
        r("Registró un pago", "negocio 6 hasta $until").let {
            assertEquals("Registró un pago", it.text); assertEquals("Angel Comercial · plan hasta el 12 ene 2027", it.sub); assertEquals("pagos", it.kind)
        }
        r("Cambió precios", "spa: 150000/1500000").let {
            assertEquals("Cambió el precio del plan Spa", it.text); assertEquals("RD$ 1,500/mes · RD$ 15,000/año", it.sub); assertEquals("planes", it.kind)
        }
        assertEquals("RD$ 1,234.50", PanelActivity.money(123450))
        r("Cambió los límites de un plan", "lavadero-pro: 20 equipos, 0 usuarios, 0 sucursales").let {
            assertEquals("Cambió los límites del plan Lavadero Pro", it.text); assertEquals("20 equipos · usuarios y sucursales sin límite", it.sub)
        }
        r("Agregó un módulo", "negocio 11 · pedido").let { assertEquals("Agregó el módulo Pedido sugerido", it.text); assertEquals("a Supermercado Rondón", it.sub) }
        assertEquals("Agregó Cotizaciones al plan Esencial", r("Agregó un módulo a un plan", "esencial · cotizaciones").text)
        assertEquals("Suspendió Spa Armonía", r("Suspendió", "negocio 5").text)
        assertEquals("Suspendió un negocio que ya no está (#99)", r("Suspendió", "negocio 99").text)
        assertEquals("Cambió el nombre de «Viejo» a «Nuevo»", r("Cambió el nombre de un negocio", "negocio 6 · «Viejo» → «Nuevo»").text)
        assertEquals("Comercial · RD$ 3,490", r("Aprobó un pago", "Comercial · RD$ 3,490.00").sub)
        // Algo que no conoce: la acción tal cual, con el nombre del negocio y la fecha en vez de milisegundos.
        r("Hizo algo nuevo", "negocio 6 el $until").let { assertEquals("Hizo algo nuevo", it.text); assertEquals("Angel Comercial el 12 ene 2027", it.sub); assertEquals("otros", it.kind) }
        // Desde cuándo está suspendido: la última suspensión que no se deshizo.
        val since = PanelActivity.suspendedSince(listOf(Triple("Suspendió", "negocio 5", 300L), Triple("Reactivó", "negocio 5", 200L), Triple("Reactivó", "negocio 6", 250L), Triple("Suspendió", "negocio 6", 100L)))
        assertEquals(mapOf(5L to 300L), since)
    }

    @Test
    fun inicioFichaRenombrarYBorrar() = testApplication {
        val c = api()
        val a = c.signup("uno@tienda.com", "Celulares Uno")
        val b = c.signup("dos@tienda.com", "Prueba Repetida")
        server.tenants.use(a.businessId) { it.applyLocal(Op.SaveSettings(mapOf("taxId" to "131-11111-1", "phone" to "809-555-0101")), "Prueba", "Nube") }
        server.control.setPaidUntil(a.businessId, System.currentTimeMillis() + 30 * 86_400_000L)
        c.postJson("/admin/v1/negocios/${b.businessId}/suspender", Suspend(true), adminToken)

        // Inicio: lo que pagan al mes los negocios al día; el mes pasado sale de lo anotado ese mes.
        val prev = ZonedDateTime.now(Tenants.ZONE).minusMonths(1)
        server.control.setSetting("panel.mensual.%04d-%02d".format(prev.year, prev.monthValue), "100000")
        val home = c.admin("/inicio").body<PanelHome>()
        assertEquals(1, home.paying)
        assertEquals(server.billing.amount(a.businessId, 1), home.monthly)
        assertEquals(100000L, home.monthlyPrev)
        assertEquals(PanelActivity.MONTH_NAMES[prev.monthValue - 1], home.prevMonthName)

        // La lista trae lo de la ficha: creado, RNC, teléfono y desde cuándo está suspendido.
        val list = c.admin("/negocios").body<List<AdminBusiness>>()
        val ra = list.first { it.id == a.businessId }
        assertEquals("131-11111-1", ra.rnc); assertEquals("809-555-0101", ra.phone); assertNotNull(ra.registered)
        assertNotNull(list.first { it.id == b.businessId }.suspendedSince)
        assertNull(ra.suspendedSince)

        // Módulos con su nombre, desde el servidor (Ventas va siempre).
        val mods = c.admin("/modulos").body<List<ModuleInfo>>()
        assertEquals(Modules.all - Modules.retired, mods.map { it.key })
        assertTrue(mods.single { it.key == "ventas" }.siempre)
        assertEquals("Pedido sugerido", mods.single { it.key == "pedido" }.nombre)
        assertEquals(listOf("PHARMACY"), mods.single { it.key == "farmacia" }.tipos)

        // Renombrar: de 2 a 80 letras; cambia en la nube y en la configuración del negocio, y queda en la actividad.
        suspend fun rename(id: Long, name: String) = c.put("/admin/v1/negocios/$id/nombre") { contentType(ContentType.Application.Json); setBody(RenameRequest(name)); header("Authorization", "Bearer $adminToken") }
        assertEquals(HttpStatusCode.BadRequest, rename(a.businessId, " x ").status)
        assertEquals(HttpStatusCode.BadRequest, rename(a.businessId, "x".repeat(81)).status)
        assertEquals(HttpStatusCode.OK, rename(a.businessId, "  Celulares   Uno Plus ").status)
        assertEquals("Celulares Uno Plus", server.control.business(a.businessId)!!.name)
        assertEquals("Celulares Uno Plus", server.tenants.repo(a.businessId).settings.value.businessName)
        val act = c.admin("/actividad").body<List<AdminLogEntry>>()
        assertEquals("Cambió el nombre de «Celulares Uno» a «Celulares Uno Plus»", act.first().text)
        assertTrue(act.any { it.text == "Suspendió Prueba Repetida" })

        // Borrar: hay que escribir el nombre; uno con pagos no se borra.
        assertEquals(HttpStatusCode.BadRequest, c.postJson("/admin/v1/negocios/${b.businessId}/borrar", DeleteBusiness("otro"), adminToken).status)
        server.control.addPayment(a.businessId, "pro", 1, 349000, "transferencia", "", "", state = "aprobado")
        assertEquals(HttpStatusCode.Conflict, c.postJson("/admin/v1/negocios/${a.businessId}/borrar", DeleteBusiness("Celulares Uno Plus"), adminToken).status)
        val dir = server.tenants.dir(b.businessId)
        assertTrue(dir.exists())
        assertEquals(HttpStatusCode.OK, c.postJson("/admin/v1/negocios/${b.businessId}/borrar", DeleteBusiness("prueba repetida"), adminToken).status)
        assertNull(server.control.business(b.businessId))
        assertNull(server.control.accountByEmail("dos@tienda.com"), "la cuenta sin otros negocios se borra: el correo queda libre")
        assertFalse(dir.exists())
        assertTrue(dir.parentFile.listFiles()!!.any { it.name.startsWith("borrado-negocio-${b.businessId}-") }, "la base queda apartada, no se pierde")
        assertEquals(listOf(a.businessId), c.admin("/negocios").body<List<AdminBusiness>>().map { it.id })
        // Su equipo ya no entra; el correo se puede usar otra vez.
        assertEquals(HttpStatusCode.Unauthorized, c.postJson("/v1/sesion/ficha", com.vitrinapos.net.TokenRequest(b.deviceId, b.deviceSecret)).status)
        c.signup("dos@tienda.com", "Prueba Nueva")
        assertEquals("Borró Prueba Repetida", c.admin("/actividad").body<List<AdminLogEntry>>().first { it.action == "Borró un negocio" }.text)
    }

    /** La ficha del negocio carga aparte sus pagos, los errores de su app (solo los suyos) y el cambio de plan programado. */
    @Test
    fun fichaConPagosErroresYCambioProgramado() = testApplication {
        val c = api()
        val a = c.signup("ficha@tienda.com", "Celulares Ficha")
        val b = c.signup("otra@tienda.com", "Otra Tienda")
        server.control.addPayment(a.businessId, "negocio", 1, 189_000, "transferencia", "REF-1", "", "aprobado")
        server.control.addPayment(b.businessId, "negocio", 1, 189_000, "transferencia", "REF-2", "")
        server.control.addAppError("huella-a", a.businessId, "eq-a", com.vitrinapos.net.AppErrorReport("IllegalStateException: prueba", screen = "More", version = "1.111.1"))
        server.control.addAppError("huella-b", b.businessId, "eq-b", com.vitrinapos.net.AppErrorReport("NullPointerException: otra", version = "1.114.1"))
        DriverManager.getConnection(url).use { it.prepareStatement("UPDATE suscripcion SET plan_programado = 'esencial', pagado_hasta = now() + interval '10 days' WHERE negocio_id = ${a.businessId}").executeUpdate() }
        server.control.forgetCache()
        val f = c.admin("/negocios/${a.businessId}/ficha").body<AdminBusinessFile>()
        assertEquals(listOf("REF-1"), f.payments.map { it.reference })
        assertEquals(listOf("huella-a"), f.errors.map { it.fingerprint })
        assertEquals("esencial", f.scheduledPlan); assertNotNull(f.scheduledFrom)
        val g = c.admin("/negocios/${b.businessId}/ficha").body<AdminBusinessFile>()
        assertEquals("", g.scheduledPlan); assertEquals(listOf("huella-b"), g.errors.map { it.fingerprint })
        // Sin la clave del panel, nada.
        assertEquals(HttpStatusCode.Unauthorized, c.get("/admin/v1/negocios/${a.businessId}/ficha").status)
    }
}
