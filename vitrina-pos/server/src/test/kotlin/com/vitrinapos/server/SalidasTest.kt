package com.vitrinapos.server

import com.vitrinapos.net.ForgotRequest
import com.vitrinapos.net.Message
import io.ktor.client.call.body
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.testing.testApplication
import kotlinx.serialization.json.Json
import java.io.IOException
import java.nio.file.Files
import java.sql.DriverManager
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Incidente del 11/12, segunda parte: un banco o el correo lentos no pueden trabar a los demás. Los correos salen en una fila
 * aparte (y no se pierden), cada banco tiene un límite de llamadas a la vez y un corte cuando no contesta, y nunca se llama a
 * un banco dentro de una transacción.
 */
class SalidasTest {
    private val baseUrl = System.getenv("TEST_DATABASE_URL")!!
    private lateinit var dbName: String
    private lateinit var url: String
    private val servers = mutableListOf<VitrinaServer>()
    private val adminToken = "admin-" + Secure.token(16)

    @BeforeTest
    fun setUp() {
        dbName = "vt_" + Secure.digits(10)
        DriverManager.getConnection(baseUrl).use { it.createStatement().execute("CREATE DATABASE $dbName") }
        url = baseUrl.replace(Regex("/[A-Za-z0-9_]+\\?"), "/$dbName?")
    }

    @AfterTest
    fun tearDown() {
        servers.forEach { s -> runCatching { s.mail.stop(200) }; runCatching { s.tenants.close() }; runCatching { s.control.close() } }
        DriverManager.getConnection(baseUrl).use { it.createStatement().execute("DROP DATABASE IF EXISTS $dbName WITH (FORCE)") }
    }

    private fun newServer(mailer: Mailer): VitrinaServer {
        val cfg = Config(url, Files.createTempDirectory("negocios").toFile(), Secure.bytes(32), Secure.bytes(32), adminToken)
        return VitrinaServer(cfg, ControlStore(url), Tenants(cfg.dataDir, cfg.masterKey), mailer).also { servers += it }
    }

    /** Un Resend de mentira: tarda lo que se le diga, puede fallar y anota lo que salió. */
    private class FakeResend : Mailer {
        override val configured = true
        @Volatile var down = false
        @Volatile var hold: CountDownLatch? = null
        val calls = AtomicInteger()
        val sent = java.util.concurrent.CopyOnWriteArrayList<Pair<String, String>>()
        override fun send(to: String, subject: String, text: String) = deliver(to, subject, text) == MailResult.SENT
        override fun deliver(to: String, subject: String, text: String): MailResult {
            calls.incrementAndGet()
            hold?.await(10, TimeUnit.SECONDS)
            if (down) throw IOException("Resend no contesta")
            sent += to to subject
            return MailResult.SENT
        }
    }

    private fun waitFor(ms: Long = 10_000, what: String, ok: () -> Boolean) {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) { if (ok()) return; Thread.sleep(20) }
        throw AssertionError("No pasó a tiempo: $what")
    }

    @Test
    fun unCorreoLentoNoDetieneLaRespuesta() = testApplication {
        val resend = FakeResend().apply { hold = CountDownLatch(1) }
        val server = newServer(resend)
        server.control.createAccount("dueno@tienda.do", "Mostrador2026", "Dueña", "Tienda", "", "pro", 14)
        application { vitrinaApi(server) }
        val c = createClient { install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) } }
        // Resend se queda callado (hasta 10 s): "Olvidé mi contraseña" contesta igual enseguida.
        val t0 = System.currentTimeMillis()
        val r = c.post("/v1/contrasena/olvide") { contentType(ContentType.Application.Json); setBody(ForgotRequest("dueno@tienda.do")) }
        val ms = System.currentTimeMillis() - t0
        assertEquals(HttpStatusCode.OK, r.status)
        assertTrue(ms < 1_000, "la respuesta esperó al correo: $ms ms")
        assertTrue(r.body<Message>().message.contains("código"))
        // El correo sale solo cuando Resend contesta, con su código.
        assertTrue(resend.sent.isEmpty())
        resend.hold!!.countDown()
        waitFor(what = "el correo del código") { resend.sent.any { it.first == "dueno@tienda.do" && it.second.startsWith("Tu código para Vitrina POS: ") } }
    }

    @Test
    fun correoQueFallaSeGuardaYSaleCuandoResendVuelve() {
        val server = newServer(LogMailer())
        val resend = FakeResend().apply { down = true }
        val store = MailStore(server.control, server.config.masterKey)
        // Con el reloj quieto: las fallas seguidas cortan el correo (y dejan de llamar a Resend) hasta que pase el minuto.
        var now = System.currentTimeMillis()
        val guard = Salidas { now }.guard("correo", "Correo (Resend)", 4, Salidas.MAIL_DOWN)
        val q = MailQueue(resend, store, guard, retryMs = listOf(30L, 30L), rescueMs = 100L, dbDelay = { 0L })
        try {
            assertTrue(q.send("ana@correo.do", "Tu código para Vitrina POS: 123456", "Tu código es 123456"))
            // Tres intentos en memoria (el primero y dos reintentos) y queda guardado en la base, cifrado.
            waitFor(what = "guardado en la base") { runCatching { store.stats().first }.getOrDefault(0) == 1 && resend.calls.get() >= 3 }
            val raw = server.control.txOwn { cn -> cn.q("SELECT datos FROM correo_pendiente") { it.getString(1) }.single() }
            assertFalse(raw.contains("123456") || raw.contains("ana@correo.do"), "el correo guardado va cifrado")
            assertEquals(1, q.info().saved)
            // Resend vuelve (y pasa el minuto del corte): la fila lo toma de la base, sale y se borra.
            resend.down = false
            now += 61_000
            waitFor(what = "enviado al volver Resend") { resend.sent.any { it.first == "ana@correo.do" } && store.stats().first == 0 }
            assertEquals(1, resend.sent.size, "una sola vez")
        } finally { q.stop(200) }
    }

    @Test
    fun alApagarLosCorreosDeLaFilaSeGuardanYSalenAlVolver() {
        val server = newServer(LogMailer())
        val store = MailStore(server.control, server.config.masterKey)
        val slow = FakeResend().apply { hold = CountDownLatch(1) }
        val q1 = MailQueue(slow, store, Salidas().guard("correo", "Correo", 4, Salidas.MAIL_DOWN), workers = 1, dbDelay = { 0L })
        repeat(5) { q1.send("cliente$it@correo.do", "Recibo $it", "Gracias") }
        // Uno se está enviando (trabado) y cuatro esperan: al apagar, nada se pierde.
        waitFor(what = "el primero enviándose") { slow.calls.get() == 1 }
        val saved = q1.stop(200)
        // El que se estaba enviando lo guarda el apagado o su propio hilo al cortarse (nunca los dos).
        assertTrue(saved in 4..5, "guardados: $saved")
        assertEquals(5, store.stats().first)
        // Lo nuevo mientras se apaga va directo a la base.
        assertTrue(q1.send("tarde@correo.do", "Recibo tarde", "Gracias"))
        assertEquals(6, store.stats().first)
        slow.hold!!.countDown()
        // Al volver a arrancar salen todos.
        val ok = FakeResend()
        val q2 = MailQueue(ok, store, Salidas().guard("correo", "Correo", 4, Salidas.MAIL_DOWN), rescueMs = 100L, dbDelay = { 0L })
        try {
            q2.start()
            waitFor(what = "los guardados enviados") { store.stats().first == 0 }
            assertEquals((0..4).map { "cliente$it@correo.do" }.toSet() + "tarde@correo.do", ok.sent.map { it.first }.toSet())
        } finally { q2.stop(200) }
    }

    @Test
    fun elCorteSeAbreConFallasSeguidasYSeCierraAlMinuto() {
        var now = 1_000_000L
        val salidas = Salidas { now }
        val opened = mutableListOf<String>()
        salidas.onOpen = { opened += it.key }
        val g = salidas.guard("azul", "Azul", 8, Salidas.BANK_DOWN)
        val calls = AtomicInteger()
        repeat(5) { assertFailsWith<IOException> { g.call<Int> { calls.incrementAndGet(); throw IOException("se venció el tiempo") } } }
        assertEquals(5, calls.get())
        assertEquals(listOf("azul"), opened)
        assertEquals("abierto", g.info().state)
        // Cortado: contesta enseguida con el mensaje, sin llamar al banco.
        val t0 = System.nanoTime()
        val e = assertFailsWith<ServiceDown> { g.call { calls.incrementAndGet() } }
        assertTrue((System.nanoTime() - t0) / 1_000_000 < 100)
        assertEquals("El banco no está contestando ahora; intenta en un minuto", e.message)
        assertEquals(HttpStatusCode.ServiceUnavailable, e.status)
        assertEquals(5, calls.get())
        // Un "no" del banco (respuesta 4xx) no cuenta como falla; un 5xx sí.
        val h = salidas.guard("paypal", "PayPal", 8, Salidas.BANK_DOWN)
        repeat(10) { h.call<Int>({ it >= 500 }) { 422 } }
        assertEquals("cerrado", h.info().state)
        // Al minuto deja pasar una de prueba; si contesta, todo vuelve a la normalidad.
        now += 60_001
        assertEquals(7, g.call { calls.incrementAndGet(); 7 })
        assertEquals("cerrado", g.info().state)
        // Si la de prueba falla, se corta otro minuto enseguida.
        repeat(5) { runCatching { g.call<Int> { throw IOException("x") } } }
        now += 60_001
        assertFailsWith<IOException> { g.call<Int> { throw IOException("sigue sin contestar") } }
        assertEquals("abierto", g.info().state)
        assertFailsWith<ServiceDown> { g.call { 1 } }
    }

    @Test
    fun cadaBancoTieneUnLimiteDeLlamadasALaVez() {
        val g = Salidas().guard("cardnet", "CardNET", 2, Salidas.BANK_DOWN, waitMs = 100)
        val release = CountDownLatch(1)
        val inside = AtomicInteger(); val most = AtomicInteger()
        val threads = (1..2).map {
            Thread { g.call { most.accumulateAndGet(inside.incrementAndGet()) { a, b -> maxOf(a, b) }; release.await(5, TimeUnit.SECONDS); inside.decrementAndGet() } }.apply { start() }
        }
        waitFor(what = "dos llamadas adentro") { inside.get() == 2 }
        assertEquals(2, g.info().inFlight)
        // La tercera no espera al banco: a los 100 ms recibe el aviso (no ocupa un hilo de los pedidos esperando).
        val t0 = System.currentTimeMillis()
        val e = assertFailsWith<ServiceDown> { g.call { most.accumulateAndGet(inside.incrementAndGet()) { a, b -> maxOf(a, b) } } }
        assertTrue(System.currentTimeMillis() - t0 < 1_000)
        assertEquals(Salidas.BANK_DOWN, e.message)
        release.countDown(); threads.forEach { it.join(5_000) }
        assertEquals(2, most.get())
        assertEquals(1L, g.info().rejected)
        // Un turno libre: pasa.
        assertEquals(3, g.call { 3 })
    }

    @Test
    fun nuncaSeLlamaAUnBancoDentroDeUnaTransaccion() {
        val server = newServer(LogMailer())
        val calls = AtomicInteger()
        server.pay.paypalHttp = { _, _, _, _ -> calls.incrementAndGet(); 200 to """{"access_token":"t"}""" }
        val keys = PayEngine.PaypalKeys("id", "secreto", false)
        // Fuera de una transacción, sí.
        server.pay.paypalTest(keys)
        assertEquals(1, calls.get())
        // Dentro de una transacción de la base central, no (y no llega a llamar).
        val e = assertFailsWith<OutboundInTransaction> { server.control.tx { server.pay.paypalTest(keys) } }
        assertTrue(e.message!!.contains("transacción"), e.message)
        // Con el candado de escritura de la base de un negocio, tampoco.
        val (_, biz) = server.control.createAccount("candado@tienda.do", "Mostrador2026", "Ana", "Tienda", "", "pro", 14)
        val repo = server.tenants.repo(biz)
        assertFailsWith<OutboundInTransaction> { synchronized(repo.writeLock) { server.pay.paypalTest(keys) } }
        assertEquals(1, calls.get())
        // Al salir, todo normal.
        server.pay.paypalTest(keys)
        assertEquals(2, calls.get())
    }

    @Test
    fun paypalCortadoDiceElMensajeYVigilanciaLoMuestra() = testApplication {
        val server = newServer(LogMailer())
        application { vitrinaApi(server) }
        val c = createClient { install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) } }
        val calls = AtomicInteger()
        server.pay.paypalHttp = { _, _, _, _ -> calls.incrementAndGet(); throw java.net.http.HttpTimeoutException("PayPal no contestó") }
        val keys = PayEngine.PaypalKeys("id", "secreto", true)
        repeat(5) { assertEquals("No se pudo hablar con PayPal. Inténtalo otra vez.", assertFailsWith<ApiError> { server.pay.paypalTest(keys) }.message) }
        assertEquals(5, calls.get())
        val e = assertFailsWith<ServiceDown> { server.pay.paypalCreate(keys, "V1", 1_000, "Plan", "https://x/ok", "https://x/no") }
        assertEquals("El banco no está contestando ahora; intenta en un minuto", e.message)
        assertEquals(5, calls.get(), "cortado no se llama a PayPal")
        // Un cobro automático no se aparta mientras está cortado.
        assertFailsWith<ServiceDown> { server.pay.ensureUp(com.vitrinapos.data.Payments.PAYPAL, true) }
        server.pay.ensureUp(com.vitrinapos.data.Payments.PAYPAL, false)
        // Vigilancia: el servicio cortado, la fila de correos y el aviso (también en el JSON del panel, sin claves).
        server.background.drain()
        val v = c.get("/admin/v1/vigilancia") { header("Authorization", "Bearer $adminToken") }
        assertEquals(HttpStatusCode.OK, v.status)
        val text = v.body<String>()
        assertFalse(text.contains("secreto"))
        val vig = Json { ignoreUnknownKeys = true }.decodeFromString(Vigilance.serializer(), text)
        val pp = vig.health.services.single { it.name == "paypal" }
        assertEquals("abierto", pp.state); assertEquals("PayPal", pp.label); assertEquals(8, pp.max)
        assertTrue("servicios" in vig.health.problems, vig.health.problems.toString())
        assertTrue(vig.health.queues.any { it.name == "correo" })
        assertTrue(vig.alerts.any { it.kind == "servicios" && it.resolvedAt == null && it.title.contains("PayPal") })
        // La revisión de cada 5 minutos lo mantiene mientras sea reciente.
        assertTrue("servicios" in server.monitor.check().problems)
    }

    @Test
    fun filaAtrasadaEsUnAviso() {
        val s = Salidas()
        val ok = QueueInfo("correo", "Correos por salir", 10, 0, 60_000)
        assertTrue(s.problems(0, listOf(ok), emptyList()).isEmpty())
        val many = QueueInfo("correo", "Correos por salir", 400, 120)
        assertEquals(setOf("colas"), s.problems(0, listOf(many), emptyList()).keys)
        val old = QueueInfo("fondo", "Recibos y avisos de fondo", 3, 0, 16 * 60_000)
        val p = s.problems(0, listOf(old), emptyList())
        assertTrue(p["colas"]!!.first.contains("recibos y avisos de fondo"), p.toString())
    }
}
