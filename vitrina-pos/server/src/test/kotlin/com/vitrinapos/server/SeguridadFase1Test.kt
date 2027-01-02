package com.vitrinapos.server

import com.vitrinapos.data.Op
import com.vitrinapos.data.RuleException
import com.vitrinapos.data.Sheets
import com.vitrinapos.net.CloudClient
import com.vitrinapos.net.DeviceCredentials
import com.vitrinapos.net.SignupRequest
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import io.ktor.server.netty.NettyApplicationEngine
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.sql.DriverManager
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * Pruebas de ataque de la fase 1 de seguridad (1 de enero de 2027): cada una intenta entrar por un hueco que encontró la
 * revisión y tiene que fallar. Si un cambio futuro lo vuelve a abrir, la prueba lo dice.
 */
class SeguridadFase1Test {
    private val baseUrl = System.getenv("TEST_DATABASE_URL")!!
    private lateinit var dbName: String
    private lateinit var jdbc: String
    private lateinit var server: VitrinaServer
    private lateinit var engine: EmbeddedServer<NettyApplicationEngine, NettyApplicationEngine.Configuration>
    private var port = 0
    private lateinit var url: String
    private val http = HttpClient.newHttpClient()

    @BeforeTest
    fun setUp() {
        dbName = "vt_" + Secure.digits(10)
        DriverManager.getConnection(baseUrl).use { it.createStatement().execute("CREATE DATABASE $dbName") }
        jdbc = baseUrl.replace(Regex("/[A-Za-z0-9_]+\\?"), "/$dbName?")
        val cfg = Config(jdbc, Files.createTempDirectory("nube").toFile(), Secure.bytes(32), Secure.bytes(32), "admin-x")
        server = VitrinaServer(cfg, ControlStore(jdbc), Tenants(cfg.dataDir, cfg.masterKey), LogMailer())
        port = ServerSocket(0).use { it.localPort }
        engine = embeddedServer(Netty, port = port, host = "127.0.0.1") { vitrinaApi(server) }.start(wait = false)
        url = "http://127.0.0.1:$port"
    }

    @AfterTest
    fun tearDown() {
        engine.stop(100, 1000)
        server.tenants.close(); server.control.close()
        DriverManager.getConnection(baseUrl).use { it.createStatement().execute("DROP DATABASE IF EXISTS $dbName") }
    }

    private fun signup(email: String = "ataque@tienda.com"): DeviceCredentials =
        CloudClient.signup(url, SignupRequest(email, "Mostrador2026", "Ana", "Colmado Ana", "GROCERY", "1234", "Caja", "Android"))!!

    private fun token(c: DeviceCredentials) = CloudClient.deviceToken(url, c).token

    private fun put(path: String, body: ByteArray, token: String): HttpResponse<String> =
        http.send(HttpRequest.newBuilder(URI(url + path)).header("Authorization", "Bearer $token").PUT(HttpRequest.BodyPublishers.ofByteArray(body)).build(),
            HttpResponse.BodyHandlers.ofString())

    private fun get(path: String, token: String): HttpResponse<ByteArray> =
        http.send(HttpRequest.newBuilder(URI(url + path)).header("Authorization", "Bearer $token").GET().build(), HttpResponse.BodyHandlers.ofByteArray())

    /** Un JPEG mínimo de verdad (empieza con FF D8 FF). */
    private val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte()) + ByteArray(200) + byteArrayOf(0xFF.toByte(), 0xD9.toByte())

    // ---------- S1: fotos disfrazadas ----------

    @Test
    fun unaPaginaOScriptDisfrazadoDeFotoNoSeGuardaNiSeEntrega() {
        val c = signup(); val t = token(c)
        val page = "<html><script>fetch('/cuenta/api/yo')</script></html>".toByteArray()
        // Con extensión de página o de script: ni se mira.
        for (n in listOf("x.html", "x.svg", "x.js", "x.htm")) assertEquals(400, put("/v1/fotos/$n", page, t).statusCode(), n)
        // Con nombre de foto pero contenido de página: se mira por dentro y se rechaza.
        assertEquals(415, put("/v1/fotos/p_1_1.jpg", page, t).statusCode())
        assertEquals(415, put("/v1/fotos/p_1_2.jpg", "<svg xmlns='http://www.w3.org/2000/svg'><script>alert(1)</script></svg>".toByteArray(), t).statusCode())
        // Una foto de verdad sí, y se entrega con su tipo fijo y reglas que no dejan correr nada.
        assertEquals(200, put("/v1/fotos/p_1_3.jpg", jpeg, t).statusCode())
        val ok = get("/v1/fotos/p_1_3.jpg", t)
        assertEquals(200, ok.statusCode())
        assertTrue(ok.headers().firstValue("Content-Type").orElse("").startsWith("image/jpeg"))
        assertTrue(ok.headers().firstValue("Content-Security-Policy").orElse("").contains("sandbox"))
        assertEquals("nosniff", ok.headers().firstValue("X-Content-Type-Options").orElse(""))
        // Un PDF (documentos de empleados) también, pero se descarga: no se abre dentro del dominio.
        assertEquals(200, put("/v1/fotos/hd_1_1.pdf", "%PDF-1.4\n%fin".toByteArray(), t).statusCode())
        assertTrue(get("/v1/fotos/hd_1_1.pdf", t).headers().firstValue("Content-Disposition").orElse("").startsWith("attachment"))
        // Algo que ya estuviera guardado de antes (una página) nunca se entrega, aunque se llame como foto.
        val dir = server.tenants.repo(c.businessId).imagesDir.apply { mkdirs() }
        File(dir, "vieja.jpg").writeBytes(page)
        File(dir, "vieja.html").writeBytes(page)
        assertEquals(404, get("/v1/fotos/vieja.jpg", t).statusCode())
        assertEquals(404, get("/v1/fotos/vieja.html", t).statusCode())
    }

    // ---------- Pedidos gigantes ----------

    /** Manda solo la cabecera de un pedido (sin el cuerpo) y devuelve el código con que contesta el servidor. */
    private fun rawStatus(head: String): Int = Socket("127.0.0.1", port).use { s ->
        s.soTimeout = 10_000
        s.getOutputStream().apply { write(head.toByteArray()); flush() }
        val line = s.getInputStream().bufferedReader().readLine().orEmpty()
        line.split(' ').getOrNull(1)?.toIntOrNull() ?: -1
    }

    @Test
    fun unPedidoDeVariosGigasSeCortaSinLeerlo() {
        val c = signup(); val t = token(c)
        // Dice que trae 5 GB: se corta de una vez (antes se leía entero a la memoria).
        assertEquals(413, rawStatus("POST /v1/operaciones HTTP/1.1\r\nHost: x\r\nAuthorization: Bearer $t\r\nContent-Type: application/json\r\nContent-Length: 5000000000\r\n\r\n"))
        assertEquals(413, rawStatus("POST /admin/v1/entrar HTTP/1.1\r\nHost: x\r\nContent-Type: application/json\r\nContent-Length: 900000000\r\n\r\n"))
        // Por partes, sin decir el tamaño: solo en las subidas que leen con tope.
        assertEquals(411, rawStatus("POST /v1/avisos/suscribir HTTP/1.1\r\nHost: x\r\nContent-Type: application/json\r\nTransfer-Encoding: chunked\r\n\r\n"))
        // Una foto que dice pesar más de 8 MB tampoco entra.
        assertEquals(413, rawStatus("PUT /v1/fotos/p_9.jpg HTTP/1.1\r\nHost: x\r\nAuthorization: Bearer $t\r\nContent-Length: 9000000\r\n\r\n"))
        // Lo normal sigue funcionando.
        assertEquals(200, put("/v1/fotos/p_9_1.jpg", jpeg, t).statusCode())
    }

    // ---------- S2: datos de clientes de Vitrina Pedidos ----------

    @Test
    fun unNegocioNoSacaLosDatosDeUnaCuentaQueNuncaLePidio() {
        val c = signup()
        // Una cuenta de Vitrina Pedidos de otra persona, que nunca ha pedido en este negocio.
        val victim = DriverManager.getConnection(jdbc).use { conn ->
            conn.prepareStatement("INSERT INTO cliente(nombre, telefono, telefono_clave, correo, hash_contrasena) VALUES ('María Privada', '8095550000', '8095550000', 'maria@privada.com', 'x') RETURNING id")
                .executeQuery().use { it.next(); it.getLong(1) }
        }
        val repo = server.tenants.repo(c.businessId)
        val op = Op.LinkShopCustomer(victim, 1L, "", "", user = "Caja")
        // La primera y la segunda vez: nunca llegan su nombre, teléfono ni correo.
        repeat(2) {
            val out = server.tienda.pagos.enrichLink(repo, op)
            assertNotEquals("María Privada", out.name)
            assertFalse(out.phone.contains("5550000"))
            assertEquals("", out.email)
        }
        // Un equipo tampoco puede decir "lo vinculó la nube" ni "correo confirmado", ni poner un correo.
        val forged = server.tienda.pagos.enrichLink(repo, Op.LinkShopCustomer(victim, 1L, "X", "", "x@x.com", verified = true, auto = true))
        assertFalse(forged.auto); assertFalse(forged.verified); assertEquals("", forged.email)
    }

    // ---------- S3: "Olvidé mi contraseña" ----------

    @Test
    fun noSePuedenPedirCodigosNiAdivinarSinFin() {
        val c = signup("tope@tienda.com")
        val acc = server.control.accountByEmail("tope@tienda.com")!!.first.id
        // A lo más 6 códigos en 24 horas.
        repeat(RESET_CODES_PER_DAY) { assertTrue(server.control.addResetCode(acc, Secure.sha256("$acc:00000$it"), 30)) }
        assertFalse(server.control.addResetCode(acc, Secure.sha256("$acc:999999"), 30), "el séptimo del día no se manda")
        // "No fui yo" (lo pide el dueño) siempre manda el suyo.
        assertTrue(server.control.addResetCode(acc, Secure.sha256("$acc:123456"), 30, force = true))
        // 20 fallos en el día bloquean aunque después llegue el código correcto.
        val fresh = signup("fallos@tienda.com").let { server.control.accountByEmail("fallos@tienda.com")!!.first.id }
        var fails = 0
        while (fails < RESET_FAILS_PER_DAY) {
            assertTrue(server.control.addResetCode(fresh, Secure.sha256("$fresh:111111"), 30, force = true))
            repeat(5) { if (fails < RESET_FAILS_PER_DAY) { assertFalse(server.control.useResetCode(fresh, Secure.sha256("$fresh:000000"))); fails++ } }
        }
        assertTrue(server.control.addResetCode(fresh, Secure.sha256("$fresh:222222"), 30, force = true))
        assertFalse(server.control.useResetCode(fresh, Secure.sha256("$fresh:222222")), "con 20 fallos en el día, ni el correcto sirve")
        // Una cuenta sin fallos sí puede con su código.
        val ok = signup("bien@tienda.com").let { server.control.accountByEmail("bien@tienda.com")!!.first.id }
        assertTrue(server.control.addResetCode(ok, Secure.sha256("$ok:333333"), 30))
        assertTrue(server.control.useResetCode(ok, Secure.sha256("$ok:333333")))
        assertTrue(c.businessId > 0)
    }

    // ---------- Cuentas nuevas por día ----------

    @Test
    fun cuentasNuevasConTopePorDia() {
        val t0 = 1_800_000_000_000L
        repeat(SIGNUPS_PER_DAY) { assertTrue(server.signupDay.allow("alta:9.9.9.9", t0 + it * 60_000L)) }
        assertFalse(server.signupDay.allow("alta:9.9.9.9", t0 + 3 * 3600_000L), "la número 11 del día no")
        assertTrue(server.signupDay.allow("alta:8.8.8.8", t0 + 3 * 3600_000L), "otra conexión sí")
        assertTrue(server.signupDay.allow("alta:9.9.9.9", t0 + 25 * 3600_000L), "al otro día sí")
    }

    // ---------- Bomba zip en el Excel de la DGII ----------

    @Test
    fun unExcelQueEscondeGigasNoLlenaLaMemoria() {
        // 150 MB de ceros comprimidos quedan en unos cientos de KB.
        val bomb = ByteArrayOutputStream().also { out ->
            ZipOutputStream(out).use { z ->
                z.putNextEntry(ZipEntry("xl/worksheets/sheet1.xml"))
                val chunk = ByteArray(1 shl 20)
                repeat(150) { z.write(chunk) }
                z.closeEntry()
            }
        }.toByteArray()
        assertTrue(bomb.size < 2 * 1024 * 1024, "el archivo es pequeño (${bomb.size} bytes)")
        assertFailsWith<RuleException> { Sheets.readXlsxSheets(bomb) }
    }

    // ---------- El registro no guarda enlaces secretos ----------

    @Test
    fun elRegistroTapaLosEnlacesSecretos() {
        assertEquals("/v1/tarjeta-plan/abc…", maskPath("/v1/tarjeta-plan/abcdefghijklmnopqrstuvwxyz0123"))
        assertEquals("/fiado/12/Zx9…/estado", maskPath("/fiado/12/Zx9kQ2mN8pL4rT6vW1yB/estado"))
        assertEquals("/v1/operaciones", maskPath("/v1/operaciones"))
        assertEquals("/v1/fotos/p_1_3.jpg", maskPath("/v1/fotos/p_1_3.jpg"))
    }
}
