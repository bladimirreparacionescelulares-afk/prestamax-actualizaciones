package com.vitrinapos.server

import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.server.testing.testApplication
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Contraseñas conocidas o en serie no se aceptan; las de verdad sí. */
class SeguridadContrasenaTest {
    @Test
    fun contrasenasConocidas() {
        listOf(
            "password1", "Password123", "P@ssw0rd1", "Clave2026", "clave123", "qwerty123", "Vitrina2026", "vitrina2026!", "admin1234",
            "12345678a", "a1234567", "abc12345", "abcd1234", "1q2w3e4r", "aaaaaaa1", "1212abab", "Santiago809", "dios12345", "teamo2026",
        ).forEach { assertNotNull(Secure.passwordProblem(it), "debió rechazar $it") }
        listOf("Mostrador2026", "Nueva2027ya", "Otra2026xyz", "MiCaja#45pesos", "BladiCel8094", "Tr0mpeta-azul7", "ganado27vacas").forEach {
            assertNull(Secure.passwordProblem(it), "debió aceptar $it")
        }
        // Lo de antes sigue igual.
        assertEquals("La contraseña lleva al menos 10 caracteres", Secure.passwordProblem("ab12"))
        assertEquals("Usa letras y números", Secure.passwordProblem("solamenteletras"))
    }

    @Test
    fun hstsSoloConDominio() = testApplication {
        val baseUrl = System.getenv("TEST_DATABASE_URL")!!
        val dbName = "vt_" + Secure.digits(10)
        java.sql.DriverManager.getConnection(baseUrl).use { it.createStatement().execute("CREATE DATABASE $dbName") }
        val url = baseUrl.replace(Regex("/[A-Za-z0-9_]+\\?"), "/$dbName?")
        val cfg = Config(url, java.nio.file.Files.createTempDirectory("negocios").toFile(), Secure.bytes(32), Secure.bytes(32), "admin-" + Secure.token(16))
        val server = VitrinaServer(cfg, ControlStore(url), Tenants(cfg.dataDir, cfg.masterKey), LogMailer())
        application { vitrinaApi(server) }
        startApplication()
        val local = client.get("/salud")
        assertNull(local.headers["Strict-Transport-Security"])
        val real = client.get("/salud") { header("Host", "api.ejemplo.com") }
        assertTrue(real.headers["Strict-Transport-Security"]!!.startsWith("max-age=31536000"))
        server.tenants.close(); server.control.close()
        java.sql.DriverManager.getConnection(baseUrl).use { it.createStatement().execute("DROP DATABASE IF EXISTS $dbName") }
    }
}
