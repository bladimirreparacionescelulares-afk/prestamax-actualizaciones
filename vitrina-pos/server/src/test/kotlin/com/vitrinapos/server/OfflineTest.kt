package com.vitrinapos.server

import com.vitrinapos.data.CartLine
import com.vitrinapos.data.PaymentMethods
import com.vitrinapos.data.ProductDraft
import com.vitrinapos.data.Repository
import com.vitrinapos.net.CloudClient
import com.vitrinapos.net.LinkState
import com.vitrinapos.net.SignupRequest
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import io.ktor.server.netty.NettyApplicationEngine
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.file.Files
import java.sql.DriverManager
import kotlin.concurrent.thread
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Sin internet la app no se queda "pensando": lo que necesita la nube avisa rápido, las ventas siguen
 * y al volver la red se reconecta sola. La red se simula con un puente que puede dejar de responder.
 */
class OfflineTest {
    private val baseUrl = System.getenv("TEST_DATABASE_URL")!!
    private lateinit var dbName: String
    private lateinit var server: VitrinaServer
    private lateinit var engine: EmbeddedServer<NettyApplicationEngine, NettyApplicationEngine.Configuration>
    private lateinit var bridge: Bridge
    private val clients = mutableListOf<Pair<Repository, CloudClient>>()

    /**
     * Puente TCP hacia el servidor. Al "caerse el internet" las conexiones abiertas se quedan mudas
     * (no responden ni se cierran) y las nuevas no conectan, como pasa en la calle.
     */
    class Bridge(private val target: Int) {
        @Volatile var down = false
        /** Red rota "a medias" (Wi-Fi sin salida): conecta, pero nadie responde. */
        @Volatile var mute = false
        val port = ServerSocket(0).use { it.localPort }
        @Volatile private var ss: ServerSocket? = null
        private val upstream = java.util.concurrent.CopyOnWriteArrayList<Socket>()
        init { listen() }
        private fun listen() {
            val server = ServerSocket().apply { reuseAddress = true; bind(InetSocketAddress("127.0.0.1", port)) }
            ss = server
            thread(isDaemon = true) {
                while (!server.isClosed) {
                    val s = runCatching { server.accept() }.getOrNull() ?: break
                    if (mute) continue
                    thread(isDaemon = true) {
                        runCatching {
                            Socket().use { t ->
                                t.connect(InetSocketAddress("127.0.0.1", target))
                                upstream += t
                                val a = thread(isDaemon = true) { runCatching { s.getInputStream().copyTo(t.getOutputStream()) }; runCatching { t.shutdownOutput() } }
                                runCatching { t.getInputStream().copyTo(s.getOutputStream()) }
                                a.join()
                            }
                        }
                        // Sin internet la conexión del equipo no se entera: queda abierta y muda.
                        if (!down) runCatching { s.close() }
                    }
                }
            }
        }
        fun cut(halfway: Boolean = false) {
            down = true; mute = halfway
            if (!halfway) ss?.close()
            upstream.forEach { runCatching { it.close() } }; upstream.clear()
        }
        fun restore() { if (!mute) listen(); down = false; mute = false }
        fun close() { ss?.close(); upstream.forEach { runCatching { it.close() } } }
    }

    @BeforeTest
    fun setUp() {
        dbName = "vt_" + Secure.digits(10)
        DriverManager.getConnection(baseUrl).use { it.createStatement().execute("CREATE DATABASE $dbName") }
        val jdbc = baseUrl.replace(Regex("/[A-Za-z0-9_]+\\?"), "/$dbName?")
        val cfg = Config(jdbc, Files.createTempDirectory("nube").toFile(), Secure.bytes(32), Secure.bytes(32), "admin-x")
        server = VitrinaServer(cfg, ControlStore(jdbc), Tenants(cfg.dataDir, cfg.masterKey), LogMailer())
        val port = ServerSocket(0).use { it.localPort }
        engine = embeddedServer(Netty, port = port, host = "127.0.0.1") { vitrinaApi(server) }.start(wait = false)
        bridge = Bridge(port)
    }

    @AfterTest
    fun tearDown() {
        clients.forEach { (r, c) -> c.stop(); runCatching { r.close() } }
        bridge.close()
        engine.stop(100, 1000)
        server.tenants.close(); server.control.close()
        DriverManager.getConnection(baseUrl).use { it.createStatement().execute("DROP DATABASE IF EXISTS $dbName") }
    }

    private fun ms(start: Long) = System.currentTimeMillis() - start

    private suspend fun <T> timed(what: String, block: suspend () -> T): Pair<Result<T>, Long> {
        val t = System.currentTimeMillis()
        val r = runCatching { block() }
        val d = ms(t)
        println("[sin internet] $what: ${d} ms → ${r.exceptionOrNull()?.message ?: "bien"}")
        return r to d
    }

    @Test
    fun sinInternetNoSeTraba() = scenario(halfway = false)

    @Test
    fun wifiSinSalidaNoSeTraba() = scenario(halfway = true)

    private fun scenario(halfway: Boolean): Unit = runBlocking {
        val url = "http://127.0.0.1:${bridge.port}"
        val creds = CloudClient.signup(url, SignupRequest("red@tienda.com", "Clave2026", "Ana", "Colmado Ana", "GROCERY", "1234", "Caja", "Android"))
        val dir = Files.createTempDirectory("equipo").toFile()
        Repository(ServerPlatform(dir, Secure.bytes(32))).apply { metaPut("deviceId", creds.deviceId); metaPut("role", "cloud"); close() }
        val repo = Repository(ServerPlatform(dir, Secure.bytes(32)))
        val c = CloudClient(repo, url, creds.deviceId, creds.deviceSecret)
        repo.remote = c
        clients += repo to c
        c.pull()
        val admin = repo.db.appUserQueries.selectAll().executeAsList().single()
        repo.currentUser.value = admin
        assertTrue(c.loginUser(admin.id, "1234"))
        repo.openCashSession(100000)
        val pid = repo.saveProduct(ProductDraft(null, "Menta", "MEN-1", null, null, 300, 500, 50.0, 1.0, "und", true, true, null, ""))
        c.start()
        withTimeout(10_000) { while (c.status.value.state != LinkState.ONLINE) delay(50) }

        // Se cae el internet.
        bridge.cut(halfway)
        val first = timed("guardar un producto (primera vez)") { repo.saveProduct(ProductDraft(null, "Chicle", "CHI-1", null, null, 300, 500, 10.0, 1.0, "und", true, true, null, "")) }
        assertTrue(first.first.isFailure)
        assertTrue(first.second < 9_000, "la primera vez avisa en pocos segundos (${first.second} ms)")
        val again = timed("guardar un producto (ya se sabe que no hay red)") { repo.saveProduct(ProductDraft(null, "Chicle", "CHI-1", null, null, 300, 500, 10.0, 1.0, "und", true, true, null, "")) }
        assertTrue(again.second < 4_000, "ya sin red avisa casi enseguida (${again.second} ms)")
        // Varios toques seguidos no se acumulan uno detrás de otro.
        val t = System.currentTimeMillis()
        (1..3).map { i -> async { runCatching { repo.saveCategory(null, "Dulces $i", 0L) } } }.awaitAll()
        val three = ms(t)
        println("[sin internet] tres guardados a la vez: $three ms")
        assertTrue(three < 6_000, "tres toques a la vez no se encadenan ($three ms)")
        // Vender sí se puede.
        val sale = timed("vender sin internet") { repo.recordSale(listOf(CartLine.of(repo.productById(pid)!!, 2.0)), null, 0, PaymentMethods.CASH, 1000, null) }
        assertTrue(sale.first.isSuccess, "${sale.first.exceptionOrNull()}")
        assertTrue(sale.second < 2_000, "la venta se guarda enseguida (${sale.second} ms)")

        // Vuelve el internet: se reconecta solo y en poco tiempo, y la venta sube.
        bridge.restore()
        val back = System.currentTimeMillis()
        withTimeout(20_000) { while (c.status.value.state != LinkState.ONLINE || repo.pendingSales.value > 0) delay(100) }
        println("[sin internet] se reconectó en ${ms(back)} ms")
        val ok = timed("guardar al volver la red") { repo.saveProduct(ProductDraft(null, "Chicle", "CHI-1", null, null, 300, 500, 10.0, 1.0, "und", true, true, null, "")) }
        assertTrue(ok.first.isSuccess, "${ok.first.exceptionOrNull()}")
    }
}
