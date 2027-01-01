package com.vitrinapos.server

import com.vitrinapos.net.DeviceCredentials
import com.vitrinapos.net.ErrorBody
import com.vitrinapos.net.SignupRequest
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.forms.submitForm
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.http.parameters
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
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

/**
 * Seguridad de Mi cuenta (maquetas S1–S5): entrar con el código, el navegador de confianza, "Dónde has entrado" y cerrar
 * una sesión, "Confirma que eres tú", activar y apagar la verificación, los correos de aviso y "No fui yo".
 */
class CuentaSeguridadTest {
    private val baseUrl = System.getenv("TEST_DATABASE_URL")!!
    private lateinit var dbName: String
    private lateinit var server: VitrinaServer
    private val box = mutableListOf<Triple<String, String, String>>()
    /** Los correos enviados (espera a que la fila de correos los entregue). */
    private val mails: List<Triple<String, String, String>> get() { server.mail.drain(); return synchronized(box) { box.toList() } }

    @BeforeTest
    fun setUp() {
        dbName = "vt_" + Secure.digits(10)
        DriverManager.getConnection(baseUrl).use { it.createStatement().execute("CREATE DATABASE $dbName") }
        val url = baseUrl.replace(Regex("/[A-Za-z0-9_]+\\?"), "/$dbName?")
        val cfg = Config(url, Files.createTempDirectory("negocios").toFile(), Secure.bytes(32), Secure.bytes(32), "admin-" + Secure.token(16))
        val mailer = object : Mailer {
            override fun send(to: String, subject: String, text: String): Boolean { synchronized(box) { box += Triple(to, subject, text) }; return true }
        }
        server = VitrinaServer(cfg, ControlStore(url), Tenants(cfg.dataDir, cfg.masterKey), mailer)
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
    private fun ip() = "10.7.0.${ipN++}"

    /** Un navegador: guarda sus cookies (sesión, paso del código y la del navegador) como lo haría Chrome. */
    private inner class Nav(val c: HttpClient, val ua: String = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) Chrome/131.0 Safari/537.36") {
        val jar = linkedMapOf<String, String>()
        fun keep(r: HttpResponse) {
            r.headers.getAll(HttpHeaders.SetCookie).orEmpty().forEach {
                val (k, v) = it.substringBefore(";").split("=", limit = 2)
                if (v.isEmpty()) jar.remove(k) else jar[k] = v
            }
        }
        fun cookies() = jar.entries.joinToString("; ") { "${it.key}=${it.value}" }
        suspend inline fun <reified T> post(path: String, body: T): HttpResponse = c.post(path) {
            contentType(ContentType.Application.Json); setBody(body); header("X-Forwarded-For", ip()); header(CuentaSesion.HEADER, "1")
            header(HttpHeaders.UserAgent, ua); header("cf-ipcity", "Santiago"); header("cf-ipcountry", "DO")
            if (jar.isNotEmpty()) header(HttpHeaders.Cookie, cookies())
        }.also { keep(it) }
        suspend fun get(path: String): HttpResponse = c.get(path) {
            header(HttpHeaders.UserAgent, ua); if (jar.isNotEmpty()) header(HttpHeaders.Cookie, cookies())
        }.also { keep(it) }
        suspend fun entrar(password: String = "Mostrador2026") = post("/cuenta/api/entrar", CuentaEntrar(EMAIL, password))
        suspend fun confirmar(code: String = "") = post("/cuenta/api/confirmar", CuentaConfirmar("Mostrador2026", code))
    }

    private val EMAIL = "seguro@correo.com"
    private suspend fun signup(): DeviceCredentials =
        server.signup(SignupRequest(EMAIL, "Mostrador2026", "Daniela Moronta", "Spa Armonía", "SPA", "1234", "DESKTOP-IHV6BPR", "Windows"))!!
    private fun accId() = server.control.accountByEmail(EMAIL)!!.first.id

    /** Activa con la app (como en la ventana S2) y devuelve el secreto y los códigos de respaldo. */
    private suspend fun Nav.activarApp(): Pair<String, List<String>> {
        assertEquals(HttpStatusCode.OK, confirmar().status)
        val start: CuentaDosPasosInicio = post("/cuenta/api/seguridad/empezar", CuentaMetodo("app")).body()
        assertTrue(start.qr.startsWith("<svg"))
        val secret = start.secret.replace(" ", "")
        val now = System.currentTimeMillis()
        val r = post("/cuenta/api/seguridad/comprobar", CuentaCodigo(Totp.code(secret, now / 30_000)))
        assertEquals(HttpStatusCode.OK, r.status, r.bodyAsText())
        return secret to r.body<CuentaRespaldo>().codes
    }

    private fun nextCode(secret: String, offset: Int = 1) = Totp.code(secret, System.currentTimeMillis() / 30_000 + offset)

    @Test
    fun entrarConElCodigoYNavegadorDeConfianza() = testApplication {
        val c = api(); signup()
        val pc = Nav(c)
        // Sin la verificación: entra directo y llega el aviso de navegador nuevo (solo la primera vez).
        assertEquals("", pc.entrar().body<CuentaYo>().step)
        assertTrue(mails.any { it.second.contains("navegador nuevo") && it.third.contains("/cuenta/no-fui-yo?t=") && it.third.contains("Santiago, RD") })
        val before = mails.size
        pc.entrar()
        assertFalse(mails.drop(before).any { it.second.contains("navegador nuevo") }, "el mismo navegador no avisa otra vez")

        val (secret, backups) = pc.activarApp()
        assertEquals(10, backups.size)
        assertTrue(mails.any { it.second.contains("verificación en dos pasos") })

        // Otro navegador: después de la contraseña pide el código (sin sesión todavía).
        val phone = Nav(c, "Mozilla/5.0 (iPhone; CPU iPhone OS 17_0 like Mac OS X) Safari/604.1")
        val step: CuentaYo = phone.entrar().body()
        assertEquals("codigo", step.step); assertEquals("app", step.method); assertTrue(step.businesses.isEmpty())
        assertFalse(phone.jar.containsKey(CuentaSesion.COOKIE))
        assertEquals(HttpStatusCode.Unauthorized, phone.get("/cuenta/api/yo").status)
        // Código malo: cuenta los intentos y anota el intento fallido.
        val bad = phone.post("/cuenta/api/entrar/codigo", CuentaCodigo("000000"))
        assertEquals(HttpStatusCode.BadRequest, bad.status)
        assertTrue(bad.body<ErrorBody>().error.contains("Te quedan 4 intentos"))
        // Sin la cookie del paso no sirve (otro navegador no puede usar el paso de este).
        val other = Nav(c)
        assertEquals(HttpStatusCode.Unauthorized, other.post("/cuenta/api/entrar/codigo", CuentaCodigo(nextCode(secret))).status)
        // El bueno, pidiendo no volver a pedirlo aquí: entra.
        val ok = phone.post("/cuenta/api/entrar/codigo", CuentaCodigo(nextCode(secret), trust = true))
        assertEquals(HttpStatusCode.OK, ok.status, ok.bodyAsText())
        assertEquals(EMAIL, ok.body<CuentaYo>().email)
        assertEquals(HttpStatusCode.OK, phone.get("/cuenta/api/yo").status)
        // Ese navegador ya no pide el código; el de la computadora (sin confianza) sí.
        phone.post("/cuenta/api/salir", mapOf<String, String>())
        assertEquals("", phone.entrar().body<CuentaYo>().step)
        assertEquals("codigo", Nav(c).entrar().body<CuentaYo>().step)
        // Un código de respaldo sirve una sola vez.
        val n1 = Nav(c); n1.entrar()
        assertEquals(HttpStatusCode.OK, n1.post("/cuenta/api/entrar/codigo", CuentaCodigo(backups[0], backup = true)).status)
        val n2 = Nav(c); n2.entrar()
        assertEquals(HttpStatusCode.BadRequest, n2.post("/cuenta/api/entrar/codigo", CuentaCodigo(backups[0], backup = true)).status)

        // "Dónde has entrado": las entradas con su navegador y lugar, la actual marcada, y el intento fallido.
        val seg: CuentaSeguridad = phone.get("/cuenta/api/seguridad").body()
        assertTrue(seg.active); assertEquals(9, seg.backupLeft)
        assertTrue(seg.accesses.any { it.current && it.browser == "Safari en iPhone" && it.place == "Santiago, RD" })
        assertTrue(seg.accesses.any { it.type == "fallido" })
        // Cerrar la sesión del iPhone desde la computadora: el iPhone queda fuera; la computadora sigue.
        val iphone = seg.accesses.first { it.current }
        val pcSeg: CuentaSeguridad = pc.post("/cuenta/api/seguridad/cerrar", CuentaCerrarSesion(iphone.id)).body()
        assertFalse(pcSeg.accesses.first { it.id == iphone.id }.open)
        assertEquals(HttpStatusCode.Unauthorized, phone.get("/cuenta/api/yo").status)
        assertEquals(HttpStatusCode.OK, pc.get("/cuenta/api/yo").status)
    }

    @Test
    fun cincoCodigosMalosBloquean() = testApplication {
        val c = api(); signup()
        val pc = Nav(c); pc.entrar(); val (secret, _) = pc.activarApp()
        val n = Nav(c); n.entrar()
        repeat(4) { assertEquals(HttpStatusCode.BadRequest, n.post("/cuenta/api/entrar/codigo", CuentaCodigo("111111")).status) }
        assertEquals(HttpStatusCode.Locked, n.post("/cuenta/api/entrar/codigo", CuentaCodigo("111111")).status)
        // Bloqueado: ni el bueno entra durante 15 minutos.
        assertEquals(HttpStatusCode.Locked, n.post("/cuenta/api/entrar/codigo", CuentaCodigo(nextCode(secret))).status)
    }

    @Test
    fun porCorreoConfirmarYApagar() = testApplication {
        val c = api(); signup()
        val pc = Nav(c); pc.entrar()
        // Activar pide confirmar primero.
        assertEquals(CuentaSesion.NEED_CONFIRM, pc.post("/cuenta/api/seguridad/empezar", CuentaMetodo("correo")).status)
        assertEquals(HttpStatusCode.BadRequest, pc.post("/cuenta/api/confirmar", CuentaConfirmar("Mala2026xyz")).status)
        assertEquals(HttpStatusCode.OK, pc.confirmar().status)
        val start: CuentaDosPasosInicio = pc.post("/cuenta/api/seguridad/empezar", CuentaMetodo("correo")).body()
        assertEquals("correo", start.method); assertEquals("seg•••••@correo.com", start.hint)
        fun lastCode() = Regex("\\b(\\d{6})\\b").find(mails.last { it.second.startsWith("Tu código para entrar") }.second)!!.groupValues[1]
        assertEquals(HttpStatusCode.OK, pc.post("/cuenta/api/seguridad/comprobar", CuentaCodigo(lastCode())).status)
        assertTrue(server.seguridad.active(accId()))

        // Entrar en otro navegador: el código llega por correo; "mandarlo otra vez" espera 45 segundos.
        val n = Nav(c)
        assertEquals("correo", n.entrar().body<CuentaYo>().method)
        assertEquals(HttpStatusCode.TooManyRequests, n.post("/cuenta/api/entrar/reenviar", mapOf<String, String>()).status)
        assertEquals(HttpStatusCode.OK, n.post("/cuenta/api/entrar/codigo", CuentaCodigo(lastCode())).status)

        // Confirmar con la verificación encendida pide también el código.
        assertEquals(CuentaSesion.NEED_CONFIRM, n.post("/cuenta/api/seguridad/apagar", mapOf<String, String>()).status)
        assertEquals(HttpStatusCode.BadRequest, n.confirmar().status, "falta el código")
        server.control.tx { it.u("UPDATE cuenta_codigo_correo SET creado = now() - interval '1 hour' WHERE cuenta_id = ?", accId()) } // ya pasaron los 45 s
        assertEquals(HttpStatusCode.OK, n.post("/cuenta/api/seguridad/codigo-correo", mapOf<String, String>()).status)
        assertEquals(HttpStatusCode.OK, n.confirmar(lastCode()).status)
        val off: CuentaSeguridad = n.post("/cuenta/api/seguridad/apagar", mapOf<String, String>()).body()
        assertFalse(off.active)
        assertTrue(mails.any { it.second == "Se apagó la verificación en dos pasos" })
        // La confirmación es de cada sesión: otro navegador recién entrado tiene que confirmar.
        val fresh = Nav(c); fresh.entrar()
        assertEquals(CuentaSesion.NEED_CONFIRM, fresh.post("/cuenta/api/seguridad/empezar", CuentaMetodo("app")).status)
    }

    @Test
    fun contrasenaCambiadaYNoFuiYo() = testApplication {
        val c = api(); val creds = signup()
        val pc = Nav(c); pc.entrar()
        val r = pc.post("/cuenta/api/contrasena", CuentaClave("Mostrador2026", "Corta2026"))
        assertEquals(HttpStatusCode.BadRequest, r.status)
        assertTrue(r.body<ErrorBody>().error.contains("10"))
        assertEquals(HttpStatusCode.OK, pc.post("/cuenta/api/contrasena", CuentaClave("Mostrador2026", "Mostrador2027")).status)
        val mail = mails.last { it.second.contains("contraseña") && it.second.contains("cambió") }
        val link = Regex("/cuenta/no-fui-yo\\?t=(\\S+)").find(mail.third)!!.groupValues[1]
        val token = java.net.URLDecoder.decode(link, Charsets.UTF_8)

        // El enlace solo muestra la página con el botón (los lectores de correo abren los enlaces: no hace nada solo).
        val page = c.get("/cuenta/no-fui-yo?t=$link")
        assertEquals(HttpStatusCode.OK, page.status)
        assertTrue(page.bodyAsText().contains("Proteger mi cuenta"))
        assertTrue(page.headers["Content-Security-Policy"].orEmpty().contains("script-src 'self'"))
        assertEquals(HttpStatusCode.OK, pc.get("/cuenta/api/yo").status, "todavía no pasó nada")
        assertTrue(c.get("/cuenta/no-fui-yo?t=inventado").bodyAsText().contains("ya no sirve"))

        // El botón: cierra Mi cuenta, la contraseña de antes deja de servir y llega un código para poner otra.
        val done = c.submitForm("/cuenta/no-fui-yo", parameters { append("t", token) })
        assertEquals(HttpStatusCode.OK, done.status)
        assertTrue(done.bodyAsText().contains("tu cuenta está protegida"))
        assertEquals(HttpStatusCode.Unauthorized, pc.get("/cuenta/api/yo").status)
        assertEquals(HttpStatusCode.Unauthorized, Nav(c).entrar("Mostrador2027").status)
        val code = Regex("\\b(\\d{6})\\b").find(mails.last().second)!!.groupValues[1]
        assertTrue(mails.last().third.contains("No fui yo"))
        // Los equipos ya autorizados siguen.
        assertNotNull(server.control.devices(creds.businessId).firstOrNull { it.id == creds.deviceId && !it.revoked })
        // Con el código pone otra contraseña (y llega el aviso de contraseña cambiada).
        val reset = c.post("/v1/contrasena/restablecer") {
            contentType(ContentType.Application.Json); header("X-Forwarded-For", ip())
            setBody(com.vitrinapos.net.ResetRequest(EMAIL, code, "Protegida2028"))
        }
        assertEquals(HttpStatusCode.OK, reset.status, reset.bodyAsText())
        assertEquals("", Nav(c).entrar("Protegida2028").body<CuentaYo>().step)
    }

    @Test
    fun noFuiYoQuitaElEquipoNuevo() = testApplication {
        val c = api(); val creds = signup()
        val token = server.avisos.noFuiYoLink("https://x", accId(), creds.deviceId).substringAfter("t=").let { java.net.URLDecoder.decode(it, Charsets.UTF_8) }
        assertEquals(HttpStatusCode.OK, c.submitForm("/cuenta/no-fui-yo", parameters { append("t", token) }).status)
        assertTrue(server.control.devices(creds.businessId).first { it.id == creds.deviceId }.revoked)
        // Seguridad (fase 1): el mismo enlace no sirve dos veces (no se puede bloquear al dueño una y otra vez).
        val again = c.submitForm("/cuenta/no-fui-yo", parameters { append("t", token) }).bodyAsText()
        assertTrue(again.contains("ya no sirve"), again.take(300))
    }
}
