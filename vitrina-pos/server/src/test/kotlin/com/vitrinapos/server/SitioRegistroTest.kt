package com.vitrinapos.server

import com.vitrinapos.data.BusinessType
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
import kotlinx.coroutines.delay
import kotlinx.serialization.json.Json
import java.nio.file.Files
import java.sql.DriverManager
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Registro desde la página web (1.68): el formulario "Empieza gratis". */
class SitioRegistroTest {
    private val baseUrl = System.getenv("TEST_DATABASE_URL")!!
    private lateinit var dbName: String
    private lateinit var server: VitrinaServer
    private val mail = LogMailer()

    @BeforeTest
    fun setUp() {
        dbName = "vt_" + Secure.digits(10)
        DriverManager.getConnection(baseUrl).use { it.createStatement().execute("CREATE DATABASE $dbName") }
        val url = baseUrl.replace(Regex("/[A-Za-z0-9_]+\\?"), "/$dbName?")
        val cfg = Config(url, Files.createTempDirectory("negocios").toFile(), Secure.bytes(32), Secure.bytes(32), "admin-" + Secure.token(16))
        server = VitrinaServer(cfg, ControlStore(url), Tenants(cfg.dataDir, cfg.masterKey), mail)
    }

    @AfterTest
    fun tearDown() {
        server.tenants.close(); server.control.close()
        DriverManager.getConnection(baseUrl).use { it.createStatement().execute("DROP DATABASE IF EXISTS $dbName") }
    }

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private fun ApplicationTestBuilder.api(): HttpClient {
        application { vitrinaApi(server) }
        return createClient { install(ContentNegotiation) { json(json) } }
    }

    private suspend fun HttpClient.alta(r: WebSignup, ip: String = "10.1.0.1"): HttpResponse = post("/sitio/registro") {
        contentType(ContentType.Application.Json); setBody(r); header("X-Forwarded-For", ip)
    }

    private val ok = WebSignup(name = "María Peña", business = "Colmado La Esquina", type = "COLMADO", whatsapp = "809-555-0123", email = "Maria@Correo.com",
        password = "mostrador12345", pin = "1234", accept = true, ms = 20_000)

    @Test
    fun creaLaCuentaConSuWhatsApp() = testApplication {
        val c = api()
        server.monitor.setEmail("dueno@vitrina.do")
        val r = c.alta(ok)
        assertEquals(HttpStatusCode.Created, r.status, r.bodyAsText())
        val d: WebSignupDone = r.body()
        assertEquals("María", d.name); assertEquals("maria@correo.com", d.email); assertNotNull(d.until)
        val acc = assertNotNull(server.control.accountByEmail("maria@correo.com")).first
        val biz = server.control.businessesOf(acc.id).single()
        assertEquals("COLMADO", biz.type)
        assertEquals("809-555-0123" to "web", server.control.businessContacts()[biz.id])
        // El dueño entra con esa cuenta desde la app (mismo correo y contraseña).
        assertEquals(1, server.businessChoices(server.checkOwner("maria@correo.com", "mostrador12345")).size)
        // Correos: bienvenida a la persona y aviso al dueño de Vitrina (salen aparte).
        repeat(50) { if (mail.sent.size < 2) delay(100) }
        val welcome = mail.sent.first { it.first == "maria@correo.com" }
        assertTrue(welcome.third.contains("/sitio/descargar/android") && welcome.third.contains("Ya tengo cuenta: entrar"))
        val alert = mail.sent.first { it.first == "dueno@vitrina.do" }
        assertTrue(alert.second.contains("Colmado La Esquina") && alert.third.contains("809-555-0123"))
        // Mismo correo otra vez: se dice en el campo del correo.
        val again = c.alta(ok.copy(business = "Otro"), ip = "10.1.0.2")
        assertEquals(HttpStatusCode.Conflict, again.status)
        assertEquals("email", again.body<WebSignupError>().field)
    }

    @Test
    fun lavaderoConPlanElegido() = testApplication {
        val c = api()
        // Tocó un plan general en los precios pero es un lavadero: entra al plan recomendado de los lavaderos.
        val general = server.publicPlans().plans.first()
        val plan = server.publicPlans().plans.first { it.kind == "CARWASH" && it.recommended }
        val r = c.alta(ok.copy(email = "lava@bladi.com", business = "Lavadero Bladi", type = "CARWASH", plan = general.id, period = "anual"))
        assertEquals(HttpStatusCode.Created, r.status, r.bodyAsText())
        assertEquals(plan.name, r.body<WebSignupDone>().plan)
        val biz = server.control.businessesOf(server.control.accountByEmail("lava@bladi.com")!!.first.id).single()
        assertEquals(plan.id, server.control.subscription(biz.id)!!.planId)
        assertEquals("anual", server.control.subscription(biz.id)!!.period)
        assertTrue(Modules.CARWASH in server.entitlements(biz.id).modules)
    }

    @Test
    fun rechazaRobotsYDatosMalos() = testApplication {
        val c = api()
        suspend fun field(r: WebSignup, ip: String): String = c.alta(r, ip).also { assertFalse(it.status.value in 200..299) }.body<WebSignupError>().field
        assertEquals("", field(ok.copy(web = "http://spam"), "10.2.0.1"))
        assertEquals("", field(ok.copy(ms = 900), "10.2.0.2"))
        assertEquals("type", field(ok.copy(type = "NADA"), "10.2.0.3"))
        assertEquals("whatsapp", field(ok.copy(whatsapp = "55"), "10.2.0.4"))
        assertEquals("email", field(ok.copy(email = "maria"), "10.2.0.5"))
        assertEquals("password", field(ok.copy(password = "solonumeros1".filter { it.isDigit() } + "123456"), "10.2.0.6"))
        assertEquals("pin", field(ok.copy(pin = "12"), "10.2.0.7"))
        assertEquals("accept", field(ok.copy(accept = false), "10.2.0.8"))
        assertTrue(server.control.allBusinesses().isEmpty())
        // Más de 20 por hora desde el mismo lugar: se frena (10 por minuto como en la app, así que en dos tandas).
        repeat(20) { i -> c.alta(ok.copy(email = "x$i@y.com"), "10.3.0.1") }
        assertEquals(HttpStatusCode.TooManyRequests, c.alta(ok.copy(email = "z@y.com"), "10.3.0.1").status)
        assertEquals(10, server.control.allBusinesses().size)
    }

    @Test
    fun formularioYGoogleAds() = testApplication {
        val c = api()
        val home = Sitio.page("")!!
        // Los tipos del formulario son los mismos de la app.
        val opts = Regex("<option value=\"([A-Z]+)\">").findAll(home).map { it.groupValues[1] }.toSet()
        assertEquals(BusinessType.entries.map { it.name }.toSet(), opts)
        assertTrue(home.contains("id=\"empezar\"") && home.contains("href=\"/sitio#empezar\">Prueba gratis"))
        assertFalse(home.contains("googletagmanager"))
        assertFalse(c.get("/sitio").headers["Content-Security-Policy"]!!.contains("google"))
        // Con la etiqueta de Google Ads en sitio.conf: se carga y la privacidad lo explica.
        val f = Files.createTempFile("sitio", ".conf").toFile().apply { writeText("SITIO_ADS=AW-123456789/AbC-dEf_1\n"); setLastModified(1_000_000L) }
        val before = System.getProperty("vitrina.sitio")
        System.setProperty("vitrina.sitio", f.path)
        try {
            val page = Sitio.page("")!!
            assertTrue(page.contains("gtag/js?id=AW-123456789\"") && page.contains("data-ads=\"AW-123456789/AbC-dEf_1\""))
            assertTrue(c.get("/sitio").headers["Content-Security-Policy"]!!.contains("https://www.googletagmanager.com"))
            assertTrue(Sitio.page("privacidad")!!.contains("Google Ads"))
            // La etiqueta de Google de las cuentas nuevas (GTM-…) también sirve.
            f.writeText("SITIO_ADS=GTM-WBRMDKZF\n"); f.setLastModified(1_500_000L)
            val gtm = Sitio.page("")!!
            assert(gtm.contains("gtm.js?id=GTM-WBRMDKZF\"") && gtm.contains("data-ads=\"GTM-WBRMDKZF\""))
            // La página de "cuenta creada" existe (ahí Google cuenta el registro) y no se indexa.
            val ok = c.get("/sitio/cuenta-creada")
            assertEquals(HttpStatusCode.OK, ok.status); assertEquals("noindex", ok.headers["X-Robots-Tag"])
            assertTrue(ok.bodyAsText().contains("id=\"alta\""))
            // Una etiqueta mal copiada no se usa.
            f.writeText("SITIO_ADS=<script>alert(1)</script>\n"); f.setLastModified(2_000_000L)
            assertFalse(Sitio.page("")!!.contains("googletagmanager"))
        } finally {
            if (before == null) System.clearProperty("vitrina.sitio") else System.setProperty("vitrina.sitio", before)
            f.delete()
        }
    }
}
