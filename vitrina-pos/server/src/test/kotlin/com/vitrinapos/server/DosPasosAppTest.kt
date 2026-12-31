package com.vitrinapos.server

import com.vitrinapos.net.AccountRequest
import com.vitrinapos.net.ChangePasswordRequest
import com.vitrinapos.net.DeviceCredentials
import com.vitrinapos.net.ErrorBody
import com.vitrinapos.net.ErrorCodes
import com.vitrinapos.net.LoginDevicesRequest
import com.vitrinapos.net.LoginRequest
import com.vitrinapos.net.OwnerLoginRequest
import com.vitrinapos.net.RemoveLoginDeviceRequest
import com.vitrinapos.net.SecondStep
import com.vitrinapos.net.SignupRequest
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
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
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * La verificación en dos pasos al entrar con el correo del dueño en la app (maqueta S6): sin encenderla nada cambia; con
 * ella, el código de la app, del correo o de respaldo, el pase de 10 minutos para no pedirlo dos veces, el bloqueo, el
 * aviso por correo del equipo nuevo y los intentos fallidos en "Dónde has entrado".
 */
class DosPasosAppTest {
    private val baseUrl = System.getenv("TEST_DATABASE_URL")!!
    private lateinit var dbName: String
    private lateinit var server: VitrinaServer
    private lateinit var mailer: LogMailer

    @BeforeTest
    fun setUp() {
        dbName = "vt_" + Secure.digits(10)
        DriverManager.getConnection(baseUrl).use { it.createStatement().execute("CREATE DATABASE $dbName") }
        val url = baseUrl.replace(Regex("/[A-Za-z0-9_]+\\?"), "/$dbName?")
        val cfg = Config(url, Files.createTempDirectory("negocios").toFile(), Secure.bytes(32), Secure.bytes(32), "admin-" + Secure.token(16))
        mailer = LogMailer()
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
        return createClient { install(ContentNegotiation) { json(json) } }
    }

    private var ipN = 1
    private suspend inline fun <reified T> HttpClient.postJson(path: String, body: T): HttpResponse = post(path) {
        contentType(ContentType.Application.Json); setBody(body); header("X-Forwarded-For", "10.7.0.${ipN++}")
        header("User-Agent", "VitrinaPOS/1.20.0")
    }

    private suspend fun signup(email: String): DeviceCredentials =
        server.signup(SignupRequest(email, PASS, "Eladio Peña", "Bladi Tech Celular", "PHONES", "1234", "Caja 1", "Windows"))!!

    private fun accOf(email: String) = server.control.accountByEmail(email)!!.first.id

    /** La enciende con la app de códigos (confirmada con el código del paso anterior); devuelve la clave y los de respaldo. */
    private fun turnOnApp(acc: Long): Pair<String, List<String>> {
        val secret = server.seguridad.startApp(acc)!!
        val step = System.currentTimeMillis() / Totp.STEP_MS
        return secret to server.seguridad.confirm(acc, Totp.code(secret, step - 1))!!
    }

    private fun mails(to: String): List<Triple<String, String, String>> { server.mail.drain(); return mailer.sent.filter { it.first == to } }

    private suspend fun HttpResponse.err(): ErrorBody = body()

    @Test
    fun sinLaVerificacionNadaCambia() = testApplication {
        val c = api()
        signup("sin2p@correo.com")
        val ok = c.postJson("/v1/sesion/equipo", LoginRequest("sin2p@correo.com", PASS, "Laptop", "Windows"))
        assertEquals(HttpStatusCode.OK, ok.status, ok.bodyAsText())
        assertNull(ok.headers[SecondStep.HEADER], "sin la verificación no hay pase")
        assertEquals(HttpStatusCode.OK, c.postJson("/v1/sesion/dueno", OwnerLoginRequest("sin2p@correo.com", PASS)).status)
        assertEquals(HttpStatusCode.OK, c.postJson("/v1/sesion/verificar", AccountRequest("sin2p@correo.com", PASS)).status)
        // La contraseña mala, igual que siempre, y queda anotada en "Dónde has entrado".
        val bad = c.postJson("/v1/sesion/equipo", LoginRequest("sin2p@correo.com", "Mala12345", "Laptop", "Windows"))
        assertEquals(HttpStatusCode.Unauthorized, bad.status)
        assertEquals("Correo o contraseña incorrectos", bad.err().error)
        assertNull(bad.err().code)
        val acc = accOf("sin2p@correo.com")
        assertTrue(server.seguridad.accesses(acc).any { it.type == "fallido" && it.browser == "App Vitrina POS" })
        // El equipo nuevo queda anotado y le llega el aviso con "No fui yo".
        assertTrue(server.seguridad.accesses(acc).any { it.type == "app" && it.browser == "App en Windows · Laptop" })
        assertTrue(mails("sin2p@correo.com").any { it.second.contains("equipo nuevo") && it.third.contains("/cuenta/no-fui-yo?t=") })
    }

    @Test
    fun conLaAppDeCodigos() = testApplication {
        val c = api()
        val email = "eladiopena@gmail.com"
        val first = signup(email)
        val acc = accOf(email)
        val (secret, backups) = turnOnApp(acc)
        val step = System.currentTimeMillis() / Totp.STEP_MS

        // Sin código: 401 con la señal, el método y el correo tapado. El texto sirve también a las apps de antes.
        val need = c.postJson("/v1/sesion/equipo", LoginRequest(email, PASS, "Laptop", "Windows"))
        assertEquals(HttpStatusCode.Unauthorized, need.status)
        val e = need.err()
        assertEquals(ErrorCodes.TWO_STEP, e.code); assertEquals("app", e.method); assertEquals("ela•••••@gmail.com", e.email)
        assertEquals(SecondStep.OLD_APP, e.error)
        assertTrue("Actualiza la app" in e.error)
        assertEquals(1, server.control.activeDeviceCount(first.businessId), "no se autorizó nada")
        // La contraseña se revisa primero: mala contraseña con código, el error de siempre.
        assertEquals("Correo o contraseña incorrectos", c.postJson("/v1/sesion/equipo", LoginRequest(email, "Mala12345", "Laptop", "Windows", code = "123456")).err().error)

        // Un código malo.
        val wrongCode = if (Totp.code(secret, step) == "000000") "111111" else "000000"
        val wrong = c.postJson("/v1/sesion/equipo", LoginRequest(email, PASS, "Laptop", "Windows", code = wrongCode))
        assertEquals(HttpStatusCode.Unauthorized, wrong.status)
        assertEquals(ErrorCodes.TWO_STEP_WRONG, wrong.err().code)
        assertEquals("El código no es correcto. Te quedan 4 intentos.", wrong.err().error)

        // El bueno: entra y trae el pase.
        val good = c.postJson("/v1/sesion/equipo", LoginRequest(email, PASS, "Laptop", "Windows", code = Totp.code(secret, step)))
        assertEquals(HttpStatusCode.OK, good.status, good.bodyAsText())
        val creds = good.body<DeviceCredentials>()
        val ticket = assertNotNull(good.headers[SecondStep.HEADER])
        assertEquals(2, server.control.activeDeviceCount(first.businessId))
        // El mismo código otra vez, no.
        val replay = c.postJson("/v1/sesion/equipo", LoginRequest(email, PASS, "Otra", "Windows", code = Totp.code(secret, step)))
        assertEquals(ErrorCodes.TWO_STEP_WRONG, replay.err().code)
        // Con el pase, sin código (los pedidos que siguen del mismo ingreso: quitar un equipo, entrar otra vez).
        val list = c.postJson("/v1/sesion/equipos", LoginDevicesRequest(email, PASS, ticket = ticket))
        assertEquals(HttpStatusCode.OK, list.status, list.bodyAsText())
        assertEquals(HttpStatusCode.Unauthorized, c.postJson("/v1/sesion/equipos", LoginDevicesRequest(email, PASS)).status)
        val quitar = c.postJson("/v1/sesion/equipos/quitar", RemoveLoginDeviceRequest(email, PASS, null, first.deviceId, "Laptop", ticket = ticket))
        assertEquals(HttpStatusCode.OK, quitar.status, quitar.bodyAsText())
        // El pase de otra cuenta, uno inventado o con la contraseña ya cambiada no sirven.
        signup("otra@correo.com")
        val otherTicket = server.stepTicket(accOf("otra@correo.com"))
        assertEquals(ErrorCodes.TWO_STEP, c.postJson("/v1/sesion/dueno", OwnerLoginRequest(email, PASS, ticket = otherTicket)).err().code)
        assertEquals(ErrorCodes.TWO_STEP, c.postJson("/v1/sesion/dueno", OwnerLoginRequest(email, PASS, ticket = "x.y")).err().code)
        assertEquals(HttpStatusCode.OK, c.postJson("/v1/sesion/dueno", OwnerLoginRequest(email, PASS, ticket = ticket)).status)

        // El equipo nuevo: en "Dónde has entrado" y el aviso por correo con "No fui yo" que quita ese equipo.
        assertTrue(server.seguridad.accesses(acc).any { it.type == "app" && it.browser == "App en Windows · Laptop" })
        val alert = mails(email).single { it.second == "Entraron con tu correo en un equipo nuevo con la app" }
        assertTrue("/cuenta/no-fui-yo?t=" in alert.third)
        val token = java.net.URLDecoder.decode(alert.third.substringAfter("no-fui-yo?t=").substringBefore("\n").trim(), Charsets.UTF_8)
        assertEquals(creds.deviceId, Secure.verify(server.config.tokenSecret, token)!!.device)

        // Un código de respaldo sirve una sola vez.
        val b1 = c.postJson("/v1/sesion/dueno", OwnerLoginRequest(email, PASS, code = backups[0], backup = true))
        assertEquals(HttpStatusCode.OK, b1.status, b1.bodyAsText())
        assertEquals(ErrorCodes.TWO_STEP_WRONG, c.postJson("/v1/sesion/dueno", OwnerLoginRequest(email, PASS, code = backups[0], backup = true)).err().code)

        // Cambiar la contraseña también lo pide; después, el pase de antes ya no vale.
        assertEquals(ErrorCodes.TWO_STEP, c.postJson("/v1/contrasena/cambiar", ChangePasswordRequest(email, PASS, "Nueva2027x")).err().code)
        val ch = c.postJson("/v1/contrasena/cambiar", ChangePasswordRequest(email, PASS, "Nueva2027x", "Laptop", code = backups[1], backup = true))
        assertEquals(HttpStatusCode.OK, ch.status, ch.bodyAsText())
        assertTrue(mails(email).any { it.second == "Tu contraseña de Vitrina POS se cambió" && "La app · Laptop" in it.third })
        assertFalse(server.stepTicketOk(acc, ticket))
        assertEquals(ErrorCodes.TWO_STEP, c.postJson("/v1/sesion/dueno", OwnerLoginRequest(email, "Nueva2027x", ticket = ticket)).err().code)
    }

    @Test
    fun bloqueoDespuesDeCincoMalos() = testApplication {
        val c = api()
        val email = "bloqueo@correo.com"
        signup(email)
        val (secret, _) = turnOnApp(accOf(email))
        val step = System.currentTimeMillis() / Totp.STEP_MS
        val bad = (0..9).map { "12345$it" }.first { b -> (step - 1..step + 1).none { Totp.code(secret, it) == b } }
        repeat(4) { i ->
            val r = c.postJson("/v1/sesion/equipo", LoginRequest(email, PASS, "Laptop", "Windows", code = bad))
            assertEquals(HttpStatusCode.Unauthorized, r.status)
            assertEquals(if (i == 3) "El código no es correcto. Te queda 1 intento." else "El código no es correcto. Te quedan ${4 - i} intentos.", r.err().error)
        }
        val locked = c.postJson("/v1/sesion/equipo", LoginRequest(email, PASS, "Laptop", "Windows", code = bad))
        assertEquals(HttpStatusCode.Locked, locked.status)
        assertEquals(ErrorCodes.TWO_STEP_LOCKED, locked.err().code)
        assertEquals("Demasiados intentos con el código. Vuelve a intentar en 15 minutos.", locked.err().error)
        // Bloqueado, ni el bueno entra.
        assertEquals(HttpStatusCode.Locked, c.postJson("/v1/sesion/equipo", LoginRequest(email, PASS, "Laptop", "Windows", code = Totp.code(secret, step + 1))).status)
    }

    @Test
    fun porCorreo() = testApplication {
        val c = api()
        val email = "correo2p@correo.com"
        signup(email)
        val acc = accOf(email)
        server.seguridad.startEmail(acc)
        server.seguridad.confirm(acc, server.seguridad.newEmailCode(acc)!!)!!
        // El código de encenderla fue hace un rato (no hay que esperar los 45 s).
        server.control.tx { cn -> cn.u("UPDATE cuenta_codigo_correo SET creado = now() - interval '2 minutes' WHERE cuenta_id = ?", acc) }
        val before = mails(email).size

        val need = c.postJson("/v1/sesion/equipo", LoginRequest(email, PASS, "Celular", "Android"))
        assertEquals(HttpStatusCode.Unauthorized, need.status)
        assertEquals(ErrorCodes.TWO_STEP, need.err().code); assertEquals("correo", need.err().method); assertEquals("cor•••••@correo.com", need.err().email)
        val sent = mails(email).drop(before).single()
        assertTrue(sent.second.startsWith("Tu código para entrar a Vitrina POS: "))
        assertTrue("Vence en 10 minutos. Si no fuiste tú, cambia tu contraseña." in sent.third)
        val code = sent.second.takeLast(6)
        // Pedirlo otra vez antes de 45 s: la misma señal, sin otro correo.
        assertEquals(ErrorCodes.TWO_STEP, c.postJson("/v1/sesion/equipo", LoginRequest(email, PASS, "Celular", "Android")).err().code)
        assertEquals(before + 1, mails(email).size)

        val ok = c.postJson("/v1/sesion/equipo", LoginRequest(email, PASS, "Celular", "Android", code = code))
        assertEquals(HttpStatusCode.OK, ok.status, ok.bodyAsText())
        assertEquals(ErrorCodes.TWO_STEP_WRONG, c.postJson("/v1/sesion/equipo", LoginRequest(email, PASS, "Celular", "Android", code = code)).err().code)
    }

    @Test
    fun lasDemasEntradasDelDueno() = testApplication {
        val c = api()
        val email = "duenoapp@correo.com"
        signup(email)
        val (secret, _) = turnOnApp(accOf(email))
        // Ver los negocios no da acceso: igual que antes (el código se pide al autorizar el equipo).
        assertEquals(HttpStatusCode.OK, c.postJson("/v1/sesion/negocios", AccountRequest(email, PASS)).status)
        // Solo el segundo paso (antes de "Cambiar de negocio").
        assertEquals(ErrorCodes.TWO_STEP, c.postJson("/v1/sesion/verificar", AccountRequest(email, PASS)).err().code)
        val v = c.postJson("/v1/sesion/verificar", AccountRequest(email, PASS, code = Totp.code(secret, System.currentTimeMillis() / Totp.STEP_MS)))
        assertEquals(HttpStatusCode.OK, v.status, v.bodyAsText())
        assertNotNull(v.headers[SecondStep.HEADER])
        // Otro negocio con la misma cuenta.
        val nb = c.postJson("/v1/negocios", com.vitrinapos.net.NewBusinessRequest(email, PASS, "Otro", "COLMADO", "Eladio", "1234", "Laptop", "Windows"))
        assertEquals(ErrorCodes.TWO_STEP, nb.err().code)
        assertEquals(1, server.control.businessesOf(accOf(email)).size)
        // Un pedido de una app de antes (sin los campos nuevos) recibe el texto que pide actualizar.
        val old = c.post("/v1/sesion/equipo") {
            contentType(ContentType.Application.Json); header("X-Forwarded-For", "10.7.1.1")
            setBody("""{"email":"$email","password":"$PASS","deviceName":"Caja vieja","platform":"Windows"}""")
        }
        assertEquals(HttpStatusCode.Unauthorized, old.status)
        assertTrue("Actualiza la app para entrar con la verificación en dos pasos" in old.bodyAsText())
    }

    companion object { const val PASS = "Mostrador2026" }
}
