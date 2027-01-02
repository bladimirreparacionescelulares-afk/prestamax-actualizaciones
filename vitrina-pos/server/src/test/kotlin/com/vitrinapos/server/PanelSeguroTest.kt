package com.vitrinapos.server

import com.vitrinapos.data.Op
import com.vitrinapos.net.Message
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
import kotlinx.serialization.json.Json
import java.nio.file.Files
import java.sql.DriverManager
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Seguridad del panel (maqueta S7): clave del panel + código de la app (PANEL_TOTP), sesión que se cierra a los 15 minutos
 * sin uso, la clave sola solo desde el mismo servidor, bloqueo tras 5 códigos malos, PANEL_IPS y el registro de lo que se
 * hizo (sin nada secreto).
 */
class PanelSeguroTest {
    private val baseUrl = System.getenv("TEST_DATABASE_URL")!!
    private var dbName: String? = null
    private lateinit var server: VitrinaServer
    private val adminToken = "admin-" + Secure.token(16)
    private val secret = Totp.newSecret()
    private var now = System.currentTimeMillis()
    private val json = Json(Op.json) { explicitNulls = false }

    private fun start(totp: String = "", ips: List<String> = emptyList()) {
        val name = "vt_" + Secure.digits(10).also { dbName = "vt_$it" }
        DriverManager.getConnection(baseUrl).use { it.createStatement().execute("CREATE DATABASE $name") }
        val url = baseUrl.replace(Regex("/[A-Za-z0-9_]+\\?"), "/$name?")
        val cfg = Config(url, Files.createTempDirectory("negocios").toFile(), Secure.bytes(32), Secure.bytes(32), adminToken, panelTotp = totp, panelIps = ips)
        server = VitrinaServer(cfg, ControlStore(url), Tenants(cfg.dataDir, cfg.masterKey), LogMailer())
        server.panelSeguro.clock = { now }
    }

    @AfterTest
    fun tearDown() {
        val name = dbName ?: return
        server.tenants.close(); server.control.close()
        DriverManager.getConnection(baseUrl).use { it.createStatement().execute("DROP DATABASE IF EXISTS $name") }
    }

    private fun ApplicationTestBuilder.api(): HttpClient {
        application { vitrinaApi(server) }
        return createClient { install(ContentNegotiation) { json(json) }; followRedirects = false }
    }

    /** [from] = la dirección de quien pide a través de Caddy; null = desde el mismo servidor (curl a 127.0.0.1). */
    private suspend fun HttpClient.adminGet(path: String, token: String?, from: String? = "190.80.1.20"): HttpResponse =
        get("/admin/v1$path") { from?.let { header("X-Forwarded-For", it) }; token?.let { header("Authorization", "Bearer $it") } }

    private suspend inline fun <reified T> HttpClient.adminPost(path: String, body: T, token: String?, from: String? = "190.80.1.20"): HttpResponse =
        post("/admin/v1$path") {
            contentType(ContentType.Application.Json); setBody(body)
            from?.let { header("X-Forwarded-For", it) }; token?.let { header("Authorization", "Bearer $it") }
            header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/131.0 Safari/537.36")
        }

    private suspend fun HttpClient.login(code: String = "", from: String? = "190.80.1.20", token: String = adminToken) =
        adminPost("/entrar", PanelLogin(token, code), null, from)

    private fun codeAt(ms: Long = now) = Totp.code(secret, ms / Totp.STEP_MS)
    private fun wrongCode(): String = listOf("111111", "222222", "333333").first { it != codeAt() && it != codeAt(now - Totp.STEP_MS) && it != codeAt(now + Totp.STEP_MS) }

    @Test
    fun sinCodigoTodoSigueComoAntes() = testApplication {
        start()
        val c = api()
        // La clave sola sigue sirviendo desde cualquier lugar (nada cambia hasta encender vitrina-panel-2fa).
        assertEquals(HttpStatusCode.OK, c.adminGet("/planes", adminToken).status)
        assertEquals(HttpStatusCode.Unauthorized, c.adminGet("/planes", "otra-clave").status)
        // El panel entra con la clave y usa una sesión (la clave no se queda en el navegador).
        val r = c.login()
        assertEquals(HttpStatusCode.OK, r.status, r.bodyAsText())
        val s: PanelSession = r.body()
        assertFalse(s.twoFactor)
        assertEquals(HttpStatusCode.OK, c.adminGet("/planes", s.token).status)
        assertEquals(HttpStatusCode.Unauthorized, c.login(token = "mala").status)
        val sec: PanelSecurity = c.adminGet("/seguridad", s.token).body()
        assertFalse(sec.twoFactor)
        assertTrue(sec.ips.isEmpty())
        assertEquals(1, sec.failed24h)
        assertEquals(PanelSeguro.LOGIN, sec.log.first().action)
        assertEquals("Chrome en Windows", sec.lastLogin?.browser)
    }

    @Test
    fun conCodigoClaveSolaSoloDesdeElServidor() = testApplication {
        start(secret)
        val c = api()
        assertEquals(HttpStatusCode.Unauthorized, c.adminGet("/planes", adminToken).status, "desde afuera la clave sola ya no sirve")
        assertEquals(HttpStatusCode.OK, c.adminGet("/planes", adminToken, from = null).status, "los comandos del servidor siguen funcionando")
        assertEquals(HttpStatusCode.BadRequest, c.login().status, "falta el código")
        assertEquals(HttpStatusCode.Unauthorized, c.login(wrongCode()).status)
        assertEquals(HttpStatusCode.Unauthorized, c.login(codeAt(), token = "mala").status, "con la clave mala no se revisa el código")
        val code = codeAt()
        val r = c.login(code)
        assertEquals(HttpStatusCode.OK, r.status, r.bodyAsText())
        val s: PanelSession = r.body()
        assertTrue(s.twoFactor)
        val ok = c.adminGet("/planes", s.token)
        assertEquals(HttpStatusCode.OK, ok.status)
        assertNotNull(ok.headers[PanelSeguro.HEADER], "cada pedido renueva la sesión")
        // El mismo código no sirve dos veces; el siguiente sí.
        assertEquals(HttpStatusCode.Unauthorized, c.login(code).status)
        now += Totp.STEP_MS
        assertEquals(HttpStatusCode.OK, c.login(codeAt()).status)
        // Una sesión firmada con otra clave o de otro tipo no entra.
        val foreign = Secure.sign(Secure.bytes(32), Claims(PanelSeguro.KIND, 0, exp = now + 60_000))
        assertEquals(HttpStatusCode.Unauthorized, c.adminGet("/planes", foreign).status)
        val device = Secure.sign(server.config.tokenSecret, Claims("eq", 1, "eq_1", exp = now + 60_000))
        assertEquals(HttpStatusCode.Unauthorized, c.adminGet("/planes", device).status)
        val sec: PanelSecurity = c.adminGet("/seguridad", s.token).body()
        assertTrue(sec.twoFactor)
        assertEquals(3, sec.failed24h)
    }

    @Test
    fun laSesionSeCierraA15MinutosSinUso() = testApplication {
        start(secret)
        val c = api()
        val first: PanelSession = c.login(codeAt()).body()
        now += 14 * 60_000L
        val r = c.adminGet("/sesion", first.token)
        assertEquals(HttpStatusCode.OK, r.status)
        val renewed = assertNotNull(r.headers[PanelSeguro.HEADER])
        now += 2 * 60_000L // 16 minutos desde que entró, 2 desde el último uso
        assertEquals(HttpStatusCode.Unauthorized, c.adminGet("/sesion", first.token).status, "la de antes ya venció")
        assertEquals(HttpStatusCode.OK, c.adminGet("/sesion", renewed).status, "la renovada sigue")
        now += 16 * 60_000L
        val closed = c.adminGet("/sesion", renewed)
        assertEquals(HttpStatusCode.Unauthorized, closed.status)
        assertTrue(closed.bodyAsText().contains(PanelSeguro.SESSION_CLOSED))
        // Aunque se use siempre, a las 12 horas hay que entrar otra vez.
        now += Totp.STEP_MS
        var t = c.login(codeAt()).body<PanelSession>().token
        repeat(72) {
            now += 10 * 60_000L
            val x = c.adminGet("/sesion", t)
            if (x.status != HttpStatusCode.OK) { assertTrue(it >= 71, "se cerró antes de las 12 horas ($it)"); return@testApplication }
            t = x.headers[PanelSeguro.HEADER]!!
        }
        throw AssertionError("la sesión duró más de 12 horas")
    }

    @Test
    fun cincoCodigosMalosBloquean15Minutos() = testApplication {
        start(secret)
        val c = api()
        repeat(4) { assertEquals(HttpStatusCode.Unauthorized, c.login(wrongCode(), from = "190.80.1.${it + 1}").status) }
        val fifth = c.login(wrongCode(), from = "190.80.1.9")
        assertEquals(HttpStatusCode.TooManyRequests, fifth.status)
        assertTrue(fifth.bodyAsText().contains("15 minutos"))
        assertEquals(HttpStatusCode.TooManyRequests, c.login(codeAt()).status, "bloqueado aunque el código sea bueno")
        // La clave del panel desde el servidor sigue sirviendo.
        assertEquals(HttpStatusCode.OK, c.adminGet("/planes", adminToken, from = null).status)
        now += 16 * 60_000L
        val r = c.login(codeAt())
        assertEquals(HttpStatusCode.OK, r.status, r.bodyAsText())
        val sec: PanelSecurity = c.adminGet("/seguridad", r.body<PanelSession>().token).body()
        assertTrue(sec.log.any { it.action.startsWith("Se bloqueó") })
        assertEquals(5, sec.failed24h)
    }

    @Test
    fun soloDesdeLasDireccionesPermitidas() = testApplication {
        start(ips = listOf("200.88.1.0/24", "2001:db8::1"))
        val c = api()
        assertEquals(HttpStatusCode.OK, c.adminGet("/planes", adminToken, from = "200.88.1.77").status)
        assertEquals(HttpStatusCode.OK, c.adminGet("/planes", adminToken, from = "2001:db8::1").status)
        assertEquals(HttpStatusCode.Forbidden, c.adminGet("/planes", adminToken, from = "8.8.8.8").status)
        assertEquals(HttpStatusCode.Forbidden, c.login(from = "8.8.8.8").status)
        assertEquals(HttpStatusCode.OK, c.adminGet("/planes", adminToken, from = null).status, "desde el servidor, siempre")
        val s: PanelSession = c.login(from = "200.88.1.5").body()
        assertEquals(HttpStatusCode.Forbidden, c.adminGet("/planes", s.token, from = "8.8.4.4").status, "la sesión tampoco sirve desde otra dirección")
        val sec: PanelSecurity = c.adminGet("/seguridad", s.token, from = "200.88.1.5").body()
        assertEquals(listOf("200.88.1.0/24", "2001:db8::1"), sec.ips)
    }

    @Test
    fun registroDeLoQueSeHizoSinNadaSecreto() = testApplication {
        start(secret)
        val c = api()
        val acc = server.control.createAccount("dueno@tecno.com", Secure.hashPassword("Mostrador2026"), "Dueño", "Tecno Celular", "PHONES", "pro", 14).first
        val s: PanelSession = c.login(codeAt()).body()
        assertEquals(HttpStatusCode.OK, c.adminPost("/planes/pro/precios", PlanPrices(349000, 3490000), s.token).status)
        val temp: TempPassword = c.adminPost("/cuentas/$acc/restablecer", Message(), s.token).body()
        // Lo que falla no se anota; lo que solo mira, tampoco.
        val biz = server.control.allBusinesses().single().id
        assertEquals(HttpStatusCode.BadRequest, c.adminPost("/negocios/$biz/plan", PlanChange("no-existe"), s.token).status)
        assertEquals(HttpStatusCode.OK, c.adminPost("/negocios/$biz/suspender", Suspend(true, "otra"), s.token).status)
        // Desde el servidor (comando) también queda, con el lugar "En el servidor".
        assertEquals(HttpStatusCode.OK, c.adminPost("/negocios/$biz/suspender", Suspend(false), adminToken, from = null).status)
        val sec: PanelSecurity = c.adminGet("/seguridad", s.token).body()
        val actions = sec.log.map { it.action }
        val planName = server.control.plans().first { it.id == "pro" }.name
        assertEquals(listOf("Reactivó a Tecno Celular", "Suspendió a Tecno Celular", "Restableció la contraseña de dueno@tecno.com", "Cambió el precio del plan $planName", PanelSeguro.LOGIN), actions)
        assertEquals("En el servidor", sec.log.first().place)
        assertEquals("Chrome en Windows", sec.log[1].detail)
        assertNull(sec.log.firstOrNull { it.action.contains("plan de") }, "el cambio que falló no se anota")
        // Nada secreto en el registro: ni la clave, ni la de la app, ni la sesión, ni la contraseña temporal.
        val all = server.control.tx { cn -> cn.q("SELECT accion || ' ' || detalle || ' ' || lugar FROM panel_registro") { it.getString(1) } }.joinToString("\n")
        for (secretText in listOf(adminToken, secret, s.token, temp.temporaryPassword, codeAt())) assertFalse(all.contains(secretText), "el registro no lleva lo secreto")
    }

    @Test
    fun direccionesYRangos() {
        assertTrue(PanelSeguro.ipMatches("200.88.1.0/24", "200.88.1.255"))
        assertFalse(PanelSeguro.ipMatches("200.88.1.0/24", "200.88.2.1"))
        assertTrue(PanelSeguro.ipMatches("190.80.1.20", "190.80.1.20"))
        assertFalse(PanelSeguro.ipMatches("190.80.1.20", "190.80.1.21"))
        assertFalse(PanelSeguro.ipMatches("190.80.1.20", "::1"))
        assertFalse(PanelSeguro.ipMatches("ejemplo.com", "93.184.216.34"), "no busca nombres")
        assertEquals(listOf("1.2.3.4", "5.6.7.0/24"), PanelSeguro.parseIps(" 1.2.3.4, 5.6.7.0/24 "))
    }
}
