package com.vitrinapos.server

import com.vitrinapos.net.*
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.routing
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import java.io.File
import java.net.ServerSocket
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.net.http.HttpTimeoutException
import java.nio.file.Files
import java.sql.DriverManager
import java.time.Duration
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Incidente del 11/12 (servidor 1.84.0): el proceso siguió vivo pero dejó de contestar (también /salud) y no se apagaba.
 * Estas pruebas usan el motor de red de verdad (Netty, como en el Droplet) y comprueban que eso ya no puede pasar.
 */
class EstabilidadTest {
    private val baseUrl = System.getenv("TEST_DATABASE_URL")!!
    private lateinit var dbName: String
    private lateinit var url: String
    private val engines = mutableListOf<io.ktor.server.engine.EmbeddedServer<*, *>>()
    private val servers = mutableListOf<VitrinaServer>()
    private val release = CountDownLatch(1)
    private val http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).proxy(java.net.ProxySelector.of(null)).build()
    private val json = Json(com.vitrinapos.data.Op.json) { explicitNulls = false; ignoreUnknownKeys = true }

    @BeforeTest
    fun setUp() {
        dbName = "vt_" + Secure.digits(10)
        DriverManager.getConnection(baseUrl).use { it.createStatement().execute("CREATE DATABASE $dbName") }
        url = baseUrl.replace(Regex("/[A-Za-z0-9_]+\\?"), "/$dbName?")
    }

    @AfterTest
    fun tearDown() {
        release.countDown()
        engines.forEach { runCatching { it.stop(100, 500) } }
        servers.forEach { runCatching { it.tenants.close() }; runCatching { it.control.close() }; runCatching { it.requests.close() } }
        DriverManager.getConnection(baseUrl).use { it.createStatement().execute("DROP DATABASE IF EXISTS $dbName WITH (FORCE)") }
    }

    private fun newServer(control: ControlStore = ControlStore(url), threads: Int = 96): VitrinaServer {
        val cfg = Config(url, Files.createTempDirectory("negocios").toFile(), Secure.bytes(32), Secure.bytes(32), "admin-" + Secure.token(8))
        return VitrinaServer(cfg, control, Tenants(cfg.dataDir, cfg.masterKey), LogMailer(), requestThreads = threads).also { servers += it }
    }

    /** Arranca el motor de verdad en un puerto libre, con una ruta de prueba que se traba (como una consulta o un banco que no responde). */
    private fun start(server: VitrinaServer): Int {
        val port = ServerSocket(0).use { it.localPort }
        val engine = vitrinaEngine(server, port, "127.0.0.1") {
            routing {
                get("/prueba/trabado") {
                    // Bloquea el hilo (no suspende), como hacían JDBC, SQLite o un banco callado en el hilo de red de Netty.
                    release.await(60, TimeUnit.SECONDS)
                    call.respondText("ya")
                }
            }
        }
        engine.start(wait = false)
        engines += engine
        return port
    }

    private fun get(port: Int, path: String, token: String? = null, timeoutS: Long = 10): HttpResponse<String> =
        http.send(req(port, path, token, timeoutS).GET().build(), HttpResponse.BodyHandlers.ofString())

    private fun getAsync(port: Int, path: String, token: String? = null, timeoutS: Long = 60): CompletableFuture<HttpResponse<String>> =
        http.sendAsync(req(port, path, token, timeoutS).GET().build(), HttpResponse.BodyHandlers.ofString())

    private fun req(port: Int, path: String, token: String?, timeoutS: Long) = HttpRequest.newBuilder(URI("http://127.0.0.1:$port$path"))
        .timeout(Duration.ofSeconds(timeoutS)).apply { token?.let { header("Authorization", "Bearer $it") } }

    /** Un negocio con su equipo autorizado: devuelve la ficha del equipo. */
    private fun deviceToken(server: VitrinaServer, port: Int): Pair<Long, String> {
        val creds = runBlocking { server.signup(SignupRequest("dueno${Secure.digits(5)}@mitienda.com", "Mostrador2026", "Ana", "Mi Tienda", "PHONES", "1234", "Caja 1", "Android")) }!!
        val body = json.encodeToString(TokenRequest.serializer(), TokenRequest(creds.deviceId, creds.deviceSecret))
        val r = http.send(req(port, "/v1/sesion/ficha", null, 10).header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(body)).build(),
            HttpResponse.BodyHandlers.ofString())
        assertEquals(200, r.statusCode(), r.body())
        return creds.businessId to json.decodeFromString(TokenResponse.serializer(), r.body()).token
    }

    private inline fun <T> timed(block: () -> T): Pair<T, Long> { val t0 = System.nanoTime(); val r = block(); return r to (System.nanoTime() - t0) / 1_000_000 }

    @Test
    fun pedidosTrabadosNoDejanSinRespuestaAlServidor() {
        val server = newServer()
        val port = start(server)
        val (_, token) = deviceToken(server, port)
        // Más pedidos trabados que hilos de red tiene Netty (antes: tantos como núcleos; en el Droplet, 1 o 2).
        val stuck = (1..12).map { getAsync(port, "/prueba/trabado") }
        Thread.sleep(500)
        assertTrue(stuck.none { it.isDone }, "los pedidos de prueba deberían seguir trabados")
        // El servidor sigue contestando: /salud, un pedido con la base central y un pedido con la base del negocio.
        val (salud, ms1) = timed { get(port, "/salud") }
        assertEquals(200, salud.statusCode())
        val (plan, ms2) = timed { get(port, "/v1/plan", token) }
        assertEquals(200, plan.statusCode(), plan.body())
        val (cambios, ms3) = timed { get(port, "/v1/cambios?desde=0", token) }
        assertEquals(200, cambios.statusCode(), cambios.body())
        assertTrue(ms1 < 2_000 && ms2 < 2_000 && ms3 < 3_000, "contestó lento: salud $ms1 ms, plan $ms2 ms, cambios $ms3 ms")
        release.countDown()
        stuck.forEach { assertEquals("ya", it.get(10, TimeUnit.SECONDS).body()) }
    }

    @Test
    fun esperarCambiosNoOcupaHilos() {
        // Solo 8 hilos de pedidos y 40 equipos esperando cambios a la vez: si cada espera ocupara un hilo, nada más contestaría.
        val server = newServer(threads = 8)
        val port = start(server)
        val (biz, token) = deviceToken(server, port)
        val last = server.tenants.repo(biz).maxSeq()
        val polls = (1..40).map { getAsync(port, "/v1/cambios?desde=$last&esperar=1", token) }
        Thread.sleep(1_000)
        assertTrue(polls.none { it.isDone }, "los equipos deberían seguir esperando cambios")
        val (plan, ms) = timed { get(port, "/v1/plan", token) }
        assertEquals(200, plan.statusCode(), plan.body())
        assertTrue(ms < 2_000, "con 40 esperas, un pedido normal tardó $ms ms")
        assertTrue(server.requests.executor.activeCount <= 1, server.requests.stats())
        // Un cambio en el negocio despierta a todos los que esperan.
        server.tenants.repo(biz).applyLocal(com.vitrinapos.data.Op.SaveCategory(null, "Despertar", 0xFF2196F3), "Dueño", "Caja 1")
        polls.forEach { r ->
            val resp = r.get(5, TimeUnit.SECONDS)
            assertEquals(200, resp.statusCode())
            assertTrue(json.decodeFromString(ApiResponse.serializer(), resp.body()).last > last)
        }
    }

    @Test
    fun sinConexionLibreAPostgresContesta503ATiempo() {
        // Grupo de 2 conexiones que espera como mucho medio segundo por una libre.
        val control = ControlStore(url, poolSize = 2, connectionTimeoutMs = 500)
        val server = newServer(control)
        val port = start(server)
        // Dos trabajos se quedan con las dos conexiones (como una fuga o un candado largo en PostgreSQL).
        val hold = CountDownLatch(1)
        val holding = CountDownLatch(2)
        repeat(2) { Thread { control.tx { holding.countDown(); hold.await(30, TimeUnit.SECONDS) } }.apply { isDaemon = true; start() } }
        assertTrue(holding.await(5, TimeUnit.SECONDS))
        try {
            val body = json.encodeToString(TokenRequest.serializer(), TokenRequest("equipo-que-no-existe", "x"))
            val (r, ms) = timed {
                http.send(req(port, "/v1/sesion/ficha", null, 10).header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(body)).build(),
                    HttpResponse.BodyHandlers.ofString())
            }
            assertEquals(503, r.statusCode(), r.body())
            assertTrue("ocupado" in r.body(), r.body())
            assertTrue(ms < 4_000, "tardó $ms ms en decir que está ocupado")
            // /salud no toca la base: sigue contestando.
            assertEquals(200, get(port, "/salud").statusCode())
            assertTrue("2 prestadas" in control.poolStats(), control.poolStats())
        } finally { hold.countDown() }
        // Al soltar las conexiones, todo vuelve a la normalidad.
        Thread.sleep(200)
        control.ping()
    }

    @Test
    fun apagadoTerminaRapidoAunConPedidosTrabados() {
        val server = newServer()
        val port = start(server)
        val (biz, token) = deviceToken(server, port)
        val last = server.tenants.repo(biz).maxSeq()
        val polls = (1..20).map { getAsync(port, "/v1/cambios?desde=$last&esperar=1", token) }
        val stuck = (1..6).map { getAsync(port, "/prueba/trabado") }
        Thread.sleep(800)
        var halted = false
        val dir = Files.createTempDirectory("diag").toFile()
        val (late, ms) = timed { shutdownServer(server, engines.single(), null, null, dir, halt = { halted = true }) }
        assertTrue(ms < 15_000, "el apagado tardó $ms ms (pasos tarde: $late)")
        assertTrue(!halted, "no debió cerrarse a la fuerza")
        // Los que esperaban cambios recibieron su respuesta enseguida (no esperaron los 25 s).
        polls.forEach { f -> runCatching { f.get(3, TimeUnit.SECONDS) }.getOrNull()?.let { assertEquals(200, it.statusCode()) } }
        assertTrue(polls.all { it.isDone }, "las esperas de cambios debieron terminar al apagar")
        stuck.forEach { it.cancel(true) }
    }

    @Test
    fun apagadoTrabadoSeCierraALaFuerzaConVolcado() {
        val dir = Files.createTempDirectory("diag").toFile()
        var code = -1
        val halted = CountDownLatch(1)
        val late = Shutdown(hardLimitMs = 600, dumpDir = dir, halt = { code = it; halted.countDown() }).run(listOf(
            Shutdown.Step("rapido", 1_000) { },
            Shutdown.Step("trabado", 300) { release.await(60, TimeUnit.SECONDS) },
            Shutdown.Step("otro-trabado", 500) { release.await(60, TimeUnit.SECONDS) },
        ))
        assertEquals(listOf("trabado", "otro-trabado"), late)
        assertTrue(halted.await(3, TimeUnit.SECONDS)); assertEquals(0, code)
        val f = dir.listFiles()!!.single { it.name.startsWith("apagado-") }
        assertTrue("apagado-trabado" in f.readText(), "el volcado debe mostrar el hilo trabado")
    }

    @Test
    fun vigiaInternoEscribeVolcadoCuandoAlgoSeTraba() {
        val dir = Files.createTempDirectory("diag").toFile()
        val lock = Object()
        val holder = CountDownLatch(1)
        // Un hilo se queda con un candado; la prueba "base" lo necesita y se traba (como un pedido esperando a otro).
        Thread({ synchronized(lock) { holder.countDown(); release.await(60, TimeUnit.SECONDS) } }, "tiene-el-candado").apply { isDaemon = true; start() }
        assertTrue(holder.await(5, TimeUnit.SECONDS))
        var now = 0L
        val vigia = Autovigia(dir, listOf(
            Autovigia.Check("salud") { },
            Autovigia.Check("base") { synchronized(lock) { } },
        ), periodMs = 30_000, stuckMs = 60_000, checkTimeoutMs = 200, info = { "Conexiones a PostgreSQL: 8 prestadas" }, clock = { now })
        try {
            assertEquals(listOf("base"), vigia.tick())   // falla, pero todavía no pasan los 60 s
            assertEquals(null, vigia.lastDump)
            now += 30_000; vigia.tick()
            assertEquals(null, vigia.lastDump)
            now += 31_000; assertEquals(listOf("base"), vigia.tick())
            val f = assertNotNull(vigia.lastDump)
            assertTrue(f.parentFile == dir && f.name.startsWith("hilos-") && f.name.endsWith(".txt"), f.name)
            val text = f.readText()
            assertTrue("Motivo: El vigía interno ve pruebas trabadas: base" in text, text.take(400))
            assertTrue("8 prestadas" in text)
            // Quién espera qué y quién lo tiene, con la pila completa.
            assertTrue("\"autovigia-base\"" in text && "BLOCKED" in text && "que tiene \"tiene-el-candado\"" in text, text)
            assertTrue("tiene el candado java.lang.Object@" in text)
            // Mientras siga trabado no escribe otro a cada rato.
            now += 30_000; vigia.tick()
            assertEquals(1, dir.listFiles()!!.size)
            // Se suelta: vuelve a estar bien.
            release.countDown(); Thread.sleep(100)
            now += 30_000; vigia.tick()
            now += 30_000; assertEquals(emptyList(), vigia.tick())
        } finally { vigia.close() }
    }

    @Test
    fun volcadosGuardaSoloLosDiezUltimos() {
        val dir = Files.createTempDirectory("diag").toFile()
        File(dir, "otro.txt").writeText("no se toca")
        val t0 = System.currentTimeMillis()
        repeat(13) { i -> assertNotNull(ThreadDump.write(dir, "prueba $i", now = t0 + i * 1_000L)) }
        val files = dir.listFiles()!!.filter { it.name.startsWith("hilos-") }
        assertEquals(10, files.size)
        assertTrue(File(dir, "otro.txt").exists())
        assertTrue(files.any { "prueba 12" in it.readText() } && files.none { "prueba 2\n" in it.readText() })
    }

    @Test
    fun envioHttpConLimiteAunqueElServidorSeQuedeCalladoAMitad() {
        // Un servidor que manda los encabezados y la mitad del cuerpo y después se queda callado (el tiempo del pedido de
        // Java no cuenta esa parte: sin límite total, el hilo esperaba para siempre).
        val ss = ServerSocket(0)
        Thread {
            runCatching {
                ss.accept().use { s ->
                    s.getInputStream().read(ByteArray(4096))
                    s.getOutputStream().apply { write("HTTP/1.1 200 OK\r\nContent-Length: 1000\r\n\r\nmitad".toByteArray()); flush() }
                    release.await(60, TimeUnit.SECONDS)
                }
            }
        }.apply { isDaemon = true; start() }
        val req = HttpRequest.newBuilder(URI("http://127.0.0.1:${ss.localPort}/")).timeout(Duration.ofMillis(800)).GET().build()
        val t0 = System.nanoTime()
        assertFailsWith<HttpTimeoutException> { http.sendWithin(req, HttpResponse.BodyHandlers.ofString(), extraMs = 400) }
        val ms = (System.nanoTime() - t0) / 1_000_000
        assertTrue(ms < 3_000, "tardó $ms ms")
        ss.close()
    }
}
